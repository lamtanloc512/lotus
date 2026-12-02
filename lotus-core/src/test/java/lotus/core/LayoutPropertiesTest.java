package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Insets;
import lotus.api.Node;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of the flexbox subset, checked on random trees in random viewports. */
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
    void childrenFollowEachOtherSeparatedByTheGap(@ForAll("trees") Node<String> tree,
                                                  @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            float gap = (float) b.style().gap().orElse(0);
            var kids = box.children();
            for (int i = 0; i + 1 < kids.size(); i++) {
                assertThat(start(b, kids.get(i + 1).bounds()))
                        .isCloseTo(end(b, kids.get(i).bounds()) + gap, within(EPS));
            }
            if (!kids.isEmpty()) {
                assertThat(start(b, kids.getFirst().bounds())).isCloseTo(start(b, content(box)), within(EPS));
            }
        }
    }

    @Property
    void childrenStayInsideTheContentBoxWhenTheyFit(@ForAll("trees") Node<String> tree,
                                                    @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            var content = content(box);
            if (!fits(b, content)) {
                continue;
            }
            for (var child : box.children()) {
                var r = child.bounds();
                assertThat(r.x()).isGreaterThanOrEqualTo(content.x() - EPS);
                assertThat(r.y()).isGreaterThanOrEqualTo(content.y() - EPS);
                assertThat(r.right()).isLessThanOrEqualTo(content.right() + EPS);
                assertThat(r.bottom()).isLessThanOrEqualTo(content.bottom() + EPS);
            }
        }
    }

    @Property
    void growersFillTheFreeSpace(@ForAll("trees") Node<String> tree, @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            var content = content(box);
            boolean hasGrower = b.children().stream().anyMatch(c -> grow(c) > 0);
            if (hasGrower && mainUsed(b) <= main(b, content) + EPS) {
                assertThat(end(b, box.children().getLast().bounds())).isCloseTo(end(b, content), within(EPS));
            }
        }
    }

    @Property
    void stretchGivesEveryChildTheFullCrossSize(@ForAll("trees") Node<String> tree,
                                                @ForAll("viewports") Size viewport) {
        for (var box : boxes(Layout.measure(tree, viewport, Trees.TEXT).root())) {
            var b = (Node.Box<String>) box.content();
            if (b.style().align().orElse(Align.STRETCH) != Align.STRETCH) {
                continue;
            }
            var content = content(box);
            for (var child : box.children()) {
                if (fixedCross(b, child.node())) {
                    continue;
                }
                assertThat(cross(b, child.bounds())).isCloseTo(cross(b, content), within(EPS));
            }
        }
    }

    @Property
    void fixedSizesReplaceIntrinsicOnes(@ForAll("trees") Node<String> tree) {
        var style = style(tree);
        var size = Layout.intrinsic(tree, Trees.TEXT);
        style.width().ifPresent(w -> assertThat(size.width()).isEqualTo((float) w));
        style.height().ifPresent(h -> assertThat(size.height()).isEqualTo((float) h));
    }

    @Property
    void intrinsicSizeOfABoxIsItsChildrenPlusGapsAndPadding(@ForAll("trees") Node<String> tree) {
        if (!(tree instanceof Node.Box<String> b) || b.style().width().isPresent() || b.style().height().isPresent()) {
            return;
        }
        var size = Layout.intrinsic(b, Trees.TEXT);
        var pad = b.style().padding().orElse(Insets.ZERO);
        float main = 0;
        float cross = 0;
        for (var child : b.children()) {
            var s = Layout.intrinsic(child, Trees.TEXT);
            main += b.axis() == Axis.ROW ? s.width() : s.height();
            cross = Math.max(cross, b.axis() == Axis.ROW ? s.height() : s.width());
        }
        main += gaps(b);
        float w = b.axis() == Axis.ROW ? main + pad.horizontal() : cross + pad.horizontal();
        float h = b.axis() == Axis.ROW ? cross + pad.vertical() : main + pad.vertical();
        assertThat(size.width()).isCloseTo(w, within(EPS));
        assertThat(size.height()).isCloseTo(h, within(EPS));
    }

    // ---- helpers -------------------------------------------------------------------------------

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

    /** Main-axis space the children's intrinsic sizes and the gaps need. */
    private static float mainUsed(Node.Box<String> b) {
        float used = gaps(b);
        for (var child : b.children()) {
            var s = Layout.intrinsic(child, Trees.TEXT);
            used += b.axis() == Axis.ROW ? s.width() : s.height();
        }
        return used;
    }

    private static Node<String> unwrap(Node<String> n) {
        return n instanceof Node.Keyed<String>(var _, var inner) ? inner : n;
    }

    private static lotus.api.Style style(Node<String> n) {
        return switch (unwrap(n)) {
            case Node.Box<String> b -> b.style();
            case Node.Text<String> t -> t.style();
            default -> lotus.api.Style.empty();
        };
    }

    private static float grow(Node<String> n) {
        return unwrap(n) instanceof Node.Spacer<String>(var g) ? g : (float) style(n).grow().orElse(0);
    }

    private static boolean fixedCross(Node.Box<String> b, Node<String> child) {
        return (b.axis() == Axis.ROW ? style(child).height() : style(child).width()).isPresent();
    }

    /** True when every child's intrinsic size fits the content box on both axes. */
    private static boolean fits(Node.Box<String> b, Rect content) {
        if (mainUsed(b) > main(b, content) + EPS) {
            return false;
        }
        boolean stretch = b.style().align().orElse(Align.STRETCH) == Align.STRETCH;
        for (var child : b.children()) {
            if (stretch && !fixedCross(b, child)) {
                continue;
            }
            var s = Layout.intrinsic(child, Trees.TEXT);
            if ((b.axis() == Axis.ROW ? s.height() : s.width()) > cross(b, content) + EPS) {
                return false;
            }
        }
        return true;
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

    private static float cross(Node.Box<String> b, Rect r) {
        return b.axis() == Axis.ROW ? r.height() : r.width();
    }
}
