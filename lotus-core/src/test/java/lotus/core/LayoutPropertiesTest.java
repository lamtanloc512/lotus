package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of the flexbox subset, checked on random trees in random viewports, from the layout's output. */
class LayoutPropertiesTest {

    private static final float EPS = 0.01f;

    @Provide
    Arbitrary<Node<String>> trees() {
        return Trees.trees();
    }

    @Provide
    Arbitrary<Size> viewports() {
        return Trees.viewports();
    }

    @Property
    void layoutIsDeterministic(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport) {
        assertThat(Layout.measure(tree, viewport, Trees.TEXT)).isEqualTo(Layout.measure(tree, viewport, Trees.TEXT));
    }

    @Property
    void rootFillsTheViewport(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport) {
        assertThat(Layout.measure(tree, viewport, Trees.TEXT).root().bounds()).isEqualTo(Rect.of(viewport));
    }

    @Property
    void childrenStartAtTheContentEdgeAndFollowEachOtherByTheGap(@ForAll("trees") Node<String> tree,
                                                                @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            float gap = (float) b.style().gap().orElse(0);
            var kids = box.children();
            if (!kids.isEmpty()) {
                assertThat(start(b, kids.getFirst().bounds())).isCloseTo(start(b, content(box)), within(EPS));
            }
            for (int i = 0; i + 1 < kids.size(); i++) {
                assertThat(start(b, kids.get(i + 1).bounds()))
                        .isCloseTo(end(b, kids.get(i).bounds()) + gap, within(EPS));
            }
        }
    }

    @Property
    void childrenSitInsideTheContentBoxWheneverTheyFit(@ForAll("trees") Node<String> tree,
                                                       @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            var content = content(box);
            float used = gaps(b);
            for (var child : box.children()) {
                used += main(b, child.bounds());
            }
            for (var child : box.children()) {
                var r = child.bounds();
                if (used <= main(b, content) + EPS) {
                    assertThat(start(b, r)).isGreaterThanOrEqualTo(start(b, content) - EPS);
                    assertThat(end(b, r)).isLessThanOrEqualTo(end(b, content) + EPS);
                }
                if (cross(b, r) <= cross(b, content) + EPS) {
                    assertThat(crossStart(b, r)).isGreaterThanOrEqualTo(crossStart(b, content) - EPS);
                    assertThat(crossStart(b, r) + cross(b, r))
                            .isLessThanOrEqualTo(crossStart(b, content) + cross(b, content) + EPS);
                }
            }
        }
    }

    /** With room to spare, growers take all of it; in a column they also give it back, never below zero. */
    @Property
    void growersFillTheFreeSpace(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            var kids = box.children();
            var growers = kids.stream().filter(k -> grow(k.node()) > 0).toList();
            if (growers.isEmpty()) {
                continue;
            }
            boolean row = b.axis() == Axis.ROW;
            float needed = gaps(b);
            for (var kid : kids) {
                if (row) {
                    needed += Layout.intrinsic(kid.node(), Trees.TEXT).width();
                }
            }
            float lastEnd = end(b, kids.getLast().bounds());
            float contentEnd = end(b, content(box));
            if (row && needed <= main(b, content(box)) + EPS) {
                assertThat(lastEnd).as("row with room").isCloseTo(contentEnd, within(EPS));
            }
            if (!row) {
                assertThat(lastEnd).isGreaterThanOrEqualTo(contentEnd - EPS);
                if (growers.stream().allMatch(g -> main(b, g.bounds()) > EPS)) {
                    assertThat(lastEnd).as("column").isCloseTo(contentEnd, within(EPS));
                }
            }
        }
    }

    /** CSS flex-shrink: nothing in a row is squeezed below its longest unbreakable run. */
    @Property
    void rowsNeverShrinkAChildBelowItsMinContent(@ForAll("trees") Node<String> tree,
                                                 @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            if (((Node.Box<String>) box.content()).axis() != Axis.ROW) {
                continue;
            }
            for (var kid : box.children()) {
                float basis = Layout.intrinsic(kid.node(), Trees.TEXT).width();
                float floor = style(kid.node()).width().isPresent()
                        ? basis : Math.min(Layout.minWidth(kid.node(), Trees.TEXT), basis);
                assertThat(kid.bounds().width()).isGreaterThanOrEqualTo(floor - EPS);
            }
        }
    }

    /** An overflowing row shrinks to fit exactly whenever its children's minimums fit. */
    @Property
    void overflowingRowsFitExactlyWhenTheirMinimumsDo(@ForAll("trees") Node<String> tree,
                                                      @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            if (b.axis() != Axis.ROW || box.children().isEmpty()) {
                continue;
            }
            float inner = content(box).width();
            float basisSum = gaps(b);
            float floor = gaps(b);
            for (var kid : box.children()) {
                float basis = Layout.intrinsic(kid.node(), Trees.TEXT).width();
                basisSum += basis;
                floor += style(kid.node()).width().isPresent()
                        ? basis : Math.min(Layout.minWidth(kid.node(), Trees.TEXT), basis);
            }
            if (basisSum > inner + EPS && floor <= inner - EPS) {
                assertThat(end(b, box.children().getLast().bounds())).isCloseTo(end(b, content(box)), within(EPS));
            }
        }
    }

    @Property
    void stretchGivesChildrenTheFullCrossSizeUpToTheirMaxWidth(@ForAll("trees") Node<String> tree,
                                                               @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            if (b.style().align().orElse(Align.STRETCH) != Align.STRETCH) {
                continue;
            }
            var content = content(box);
            for (var child : box.children()) {
                var s = style(child.node());
                if ((b.axis() == Axis.ROW ? s.height() : s.width()).isPresent()) {
                    continue;
                }
                float expected = b.axis() == Axis.ROW
                        ? content.height()
                        : Math.min(content.width(), (float) s.maxWidth().orElse(Float.POSITIVE_INFINITY));
                assertThat(cross(b, child.bounds())).isCloseTo(expected, within(EPS));
            }
        }
    }

    /** Measuring and arranging must agree: a box placed at its natural size is exactly filled by its children. */
    @Property
    void aBoxAtItsNaturalSizeIsExactlyFilledByItsChildren(@ForAll("trees") Node<String> tree,
                                                          @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            var s = b.style();
            if (s.width().isPresent() || s.height().isPresent() || b.children().stream().anyMatch(c -> grow(c) > 0)) {
                continue;
            }
            var natural = Layout.size(box.node(), box.bounds().width(), Trees.TEXT);
            if (Math.abs(natural.width() - box.bounds().width()) > EPS
                    || Math.abs(natural.height() - box.bounds().height()) > EPS) {
                continue; // stretched or squeezed by its parent: not at its natural size
            }
            var pad = s.padding().orElse(Insets.ZERO);
            float used = gaps(b) + (b.axis() == Axis.ROW ? pad.horizontal() : pad.vertical());
            for (var child : box.children()) {
                used += main(b, child.bounds());
            }
            // a row squeezed below its unwrapped width (by maxWidth or a narrow parent) lets content overflow,
            // as CSS max-width does; it may overflow but never leaves slack. Otherwise the fit is exact.
            float unwrapped = gaps(b) + pad.horizontal();
            for (var child : b.children()) {
                unwrapped += Layout.intrinsic(child, Trees.TEXT).width();
            }
            boolean squeezed = b.axis() == Axis.ROW && unwrapped > box.bounds().width() + EPS;
            if (squeezed) {
                assertThat(used).as("squeezed row").isGreaterThanOrEqualTo(main(b, box.bounds()) - EPS);
            } else {
                assertThat(used).as("children of %s", b.axis()).isCloseTo(main(b, box.bounds()), within(EPS));
            }
        }
    }

    @Property
    void maxWidthIsNeverExceededByMeasuring(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport) {
        var style = style(tree);
        if (style.maxWidth().isPresent() && style.width().isEmpty()) {
            assertThat(Layout.size(tree, viewport.width(), Trees.TEXT).width())
                    .isLessThanOrEqualTo((float) style.maxWidth().getAsDouble() + EPS);
        }
    }

    @Property
    void fixedSizesReplaceNaturalOnes(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport) {
        var style = style(tree);
        var size = Layout.size(tree, viewport.width(), Trees.TEXT);
        style.height().ifPresent(h -> assertThat(size.height()).isEqualTo((float) h));
        if (style.maxWidth().isEmpty()) {
            style.width().ifPresent(w -> assertThat(size.width())
                    .isEqualTo(Math.min((float) w, viewport.width())));
        }
    }

    @Property
    void unboundedSizeOfABoxIsItsChildrenPlusGapsAndPadding(@ForAll("trees") Node<String> tree) {
        if (!(tree instanceof Node.Box<String> b) || b.style().width().isPresent()
                || b.style().height().isPresent() || b.style().maxWidth().isPresent() || growsFromAWidth(b)) {
            return;
        }
        var size = Layout.intrinsic(b, Trees.TEXT);
        var pad = b.style().padding().orElse(Insets.ZERO);
        float main = gaps(b);
        float cross = 0;
        for (var child : b.children()) {
            var s = Layout.intrinsic(child, Trees.TEXT);
            main += b.axis() == Axis.ROW ? s.width() : s.height();
            cross = Math.max(cross, b.axis() == Axis.ROW ? s.height() : s.width());
        }
        float w = b.axis() == Axis.ROW ? main + pad.horizontal() : cross + pad.horizontal();
        float h = b.axis() == Axis.ROW ? cross + pad.vertical() : main + pad.vertical();
        assertThat(size.width()).isCloseTo(w, within(EPS));
        assertThat(size.height()).isCloseTo(h, within(EPS));
    }

    // ---- helpers -------------------------------------------------------------------------------

    /**
     * Whether a box under {@code node} grows from a set width (CSS {@code width: 0; flex-grow: 1}). Its height
     * follows the width its row hands it, which a box measured on its own (with no room to grow into) and the
     * same box measured inside its parent (at the width the parent settled on) do not share: the sum law does not
     * hold for it, as in CSS.
     */
    private static boolean growsFromAWidth(Node<String> node) {
        var inner = node instanceof Node.Keyed<String>(var _, var n) ? n : node;
        var style = style(inner);
        if (style.width().isPresent() && style.grow().orElse(0) > 0) {
            return true;
        }
        return inner instanceof Node.Box<String> box && box.children().stream().anyMatch(c -> growsFromAWidth(c));
    }

    static List<LayoutBox<String>> boxes(LayoutBox<String> root) {
        var out = new ArrayList<LayoutBox<String>>();
        collect(root, out);
        return out;
    }

    private static void collect(LayoutBox<String> box, List<LayoutBox<String>> out) {
        if (box.content() instanceof Node.Box<String>) {
            out.add(box);
        }
        for (var child : box.children()) {
            collect(child, out);
        }
    }

    private static Rect content(LayoutBox<String> box) {
        var b = (Node.Box<String>) box.content();
        return box.bounds().inset(b.style().padding().orElse(Insets.ZERO));
    }

    private static float gaps(Node.Box<String> b) {
        int n = b.children().size();
        return n > 1 ? (float) b.style().gap().orElse(0) * (n - 1) : 0;
    }

    private static Node<String> unwrap(Node<String> n) {
        return n instanceof Node.Keyed<String>(var _, var inner) ? inner : n;
    }

    private static Style style(Node<String> n) {
        return switch (unwrap(n)) {
            case Node.Box<String> b -> b.style();
            case Node.Text<String> t -> t.style();
            case Node.Input<String> in -> in.style();
            case Node.Editor<String> ed -> ed.style();
            case Node.Graphic<String> g -> g.style();
            case Node.Picture<String> p -> p.style();
            case Node.Drawing<String> d -> d.style();
            case Node.Grid<String> g -> g.style();
            case Node.Spacer<String> _, Node.Keyed<String> _, Node.Bind<String> _, Node.Split<String> _ -> Style.empty();
        };
    }

    private static float grow(Node<String> n) {
        return unwrap(n) instanceof Node.Spacer<String>(var g) ? g : (float) style(n).grow().orElse(0);
    }

    private static float start(Node.Box<String> b, Rect r) {
        return b.axis() == Axis.ROW ? r.x() : r.y();
    }

    private static float end(Node.Box<String> b, Rect r) {
        return b.axis() == Axis.ROW ? r.right() : r.bottom();
    }

    private static float main(Node.Box<String> b, Rect r) {
        return b.axis() == Axis.ROW ? r.width() : r.height();
    }

    private static float crossStart(Node.Box<String> b, Rect r) {
        return b.axis() == Axis.ROW ? r.y() : r.x();
    }

    private static float cross(Node.Box<String> b, Rect r) {
        return b.axis() == Axis.ROW ? r.height() : r.width();
    }
}
