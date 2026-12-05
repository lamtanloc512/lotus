package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Axis;
import lotus.api.Key;
import lotus.api.Node;
import lotus.api.ScrollAnchor;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A windowed column in a scrolling box ({@link Style#windowed}). Laws: a child with a box has the box the column gives
 * it unwindowed; the children with boxes are a run that holds every child the scrolling box shows and one that asks
 * to be revealed; the column is as
 * tall as unwindowed; the tree covers the windows it was laid out for; and laying it out
 * again from the last layout gives what a layout from nothing gives.
 */
class WindowedLayoutLawsTest {

    private static final Size VIEWPORT = Size.of(400, 300);
    private static final NodeId SCROLLER = NodeId.ROOT;

    record Case(List<Node<String>> children, boolean end, Windows windows) {
    }

    private static Node<String> tree(Case c, boolean windowed) {
        var keyed = new ArrayList<Node<String>>();
        for (int i = 0; i < c.children().size(); i++) {
            keyed.add(new Node.Keyed<>(Key.of("item-" + i), c.children().get(i)));
        }
        var column = new Node.Box<>(Axis.COLUMN, keyed, Style.empty().gap(6).windowed(windowed), List.of());
        return new Node.Box<>(Axis.COLUMN, List.<Node<String>>of(column),
                Style.empty().scrollY(c.end() ? ScrollAnchor.END : ScrollAnchor.START), List.of());
    }

    private static LayoutBox<String> column(Measured<String> m) {
        return m.root().children().getFirst();
    }

    private static Map<Object, LayoutBox<String>> byKey(LayoutBox<String> column) {
        var out = new HashMap<Object, LayoutBox<String>>();
        for (var child : column.children()) {
            out.put(((Node.Keyed<String>) child.node()).key(), child);
        }
        return out;
    }

    @Property(tries = 300)
    void aChildWithABoxHasItsUnwindowedBox(@ForAll("cases") Case c) {
        var whole = byKey(column(Layout.measure(tree(c, false), VIEWPORT, Trees.TEXT, null, c.windows())));
        var windowed = column(Layout.measure(tree(c, true), VIEWPORT, Trees.TEXT, null, c.windows()));
        for (var child : windowed.children()) {
            assertThat(child).isEqualTo(whole.get(((Node.Keyed<String>) child.node()).key()));
        }
    }

    @Property(tries = 300)
    void theColumnIsAsTallAsUnwindowed(@ForAll("cases") Case c) {
        var whole = column(Layout.measure(tree(c, false), VIEWPORT, Trees.TEXT, null, c.windows()));
        var windowed = column(Layout.measure(tree(c, true), VIEWPORT, Trees.TEXT, null, c.windows()));
        assertThat(windowed.bounds()).isEqualTo(whole.bounds());
    }

    @Property(tries = 300)
    void everyChildShownHasABox(@ForAll("cases") Case c) {
        var whole = Layout.measure(tree(c, false), VIEWPORT, Trees.TEXT, null, c.windows());
        var laid = Layout.measure(tree(c, true), VIEWPORT, Trees.TEXT, null, c.windows());
        var placed = laid.windows().getFirst();
        float max = Scrolling.maxOffset(whole.root());
        float at = Windows.offset(c.windows().offsets().get(SCROLLER), c.end(), max);
        var kept = byKey(column(laid)).keySet();
        var all = column(whole).children();
        int lastIn = -1;
        for (int i = 0; i < all.size(); i++) {
            var r = all.get(i).bounds();
            boolean shown = r.bottom() > at && r.y() < at + VIEWPORT.height();
            boolean has = kept.contains(((Node.Keyed<String>) all.get(i).node()).key());
            if (shown) {
                assertThat(has).as("child %d is shown", i).isTrue();
            }
            if (has) {
                assertThat(lastIn).as("the children with boxes are a run").isIn(-1, i - 1);
                lastIn = i;
            }
        }
        assertThat(placed.covers(c.windows())).isTrue();
    }

    @Property(tries = 300)
    void aChildThatAsksToBeRevealedHasABoxAndTheRunReachesIt(@ForAll("cases") Case c, @ForAll int pick) {
        if (c.children().isEmpty()) {
            return;
        }
        int at = Math.floorMod(pick, c.children().size());
        var children = new ArrayList<>(c.children());
        children.set(at, new Node.Box<>(Axis.COLUMN, List.of(), Style.empty().height(18).reveal(true), List.of()));
        var asked = new Case(children, c.end(), c.windows());
        var whole = byKey(column(Layout.measure(tree(asked, false), VIEWPORT, Trees.TEXT, null, asked.windows())));
        var laid = Layout.measure(tree(asked, true), VIEWPORT, Trees.TEXT, null, asked.windows());
        var kept = column(laid).children();
        assertThat(byKey(column(laid))).containsKey(Key.of("item-" + at));
        int lastIn = -1;
        for (int i = 0; i < children.size(); i++) {
            var key = Key.of("item-" + i);
            var box = byKey(column(laid)).get(key);
            if (box != null) {
                assertThat(box).isEqualTo(whole.get(key));
                assertThat(lastIn).as("the children with boxes are a run").isIn(-1, i - 1);
                lastIn = i;
            }
        }
        assertThat(kept).isNotEmpty();
        assertThat(laid.windows().getFirst().covers(asked.windows())).isTrue();
    }

    @Property(tries = 200)
    void layingOutAgainGivesWhatAFreshLayoutGives(@ForAll("cases") Case c, @ForAll("cases") Case before) {
        var tree = tree(c, true);
        var fresh = Layout.measure(tree, VIEWPORT, Trees.TEXT, null, c.windows());
        var earlier = Layout.measure(tree, VIEWPORT, Trees.TEXT, null, before.windows());
        assertThat(Layout.measure(tree, VIEWPORT, Trees.TEXT, earlier, c.windows())).isEqualTo(fresh);
        var other = Layout.measure(tree(before, true), VIEWPORT, Trees.TEXT, null, before.windows());
        assertThat(Layout.measure(tree, VIEWPORT, Trees.TEXT, other, c.windows())).isEqualTo(fresh);
    }

    @Property(tries = 100)
    void aColumnWithAnUnkeyedChildPlacesThemAll(@ForAll("cases") Case c) {
        var children = new ArrayList<Node<String>>(c.children());
        children.add(new Node.Box<>(Axis.COLUMN, List.of(), Style.empty().height(10), List.of()));
        var column = new Node.Box<>(Axis.COLUMN, children, Style.empty().windowed(true), List.of());
        var tree = new Node.Box<>(Axis.COLUMN, List.<Node<String>>of(column), Style.empty().scrollY(ScrollAnchor.START),
                List.of());
        var laid = Layout.measure(tree, VIEWPORT, Trees.TEXT, null, c.windows());
        assertThat(column(laid).children()).hasSize(children.size());
        assertThat(laid.windows()).isEmpty();
    }

    @Provide
    Arbitrary<Case> cases() {
        Arbitrary<Node<String>> child = Arbitraries.oneOf(
                Arbitraries.floats().between(4, 260).map(h -> new Node.Box<String>(Axis.COLUMN, List.of(),
                        Style.empty().height(h), List.of())),
                Trees.trees());
        var windows = Arbitraries.oneOf(Arbitraries.just(Windows.NONE),
                Arbitraries.floats().between(-50, 6000).map(at -> new Windows(Map.of(SCROLLER, at))));
        return Combinators.combine(child.list().ofMinSize(0).ofMaxSize(80), Arbitraries.of(true, false), windows)
                .as(Case::new);
    }
}
