package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import lotus.api.Axis;
import lotus.api.Drag;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Split panes: the tree kept in line with the open tabs, and splitting, focusing and closing in Lotuspad. */
class PanesTest {

    /** One step of what a user does: split, focus, show, drop, resize, or the tabs change. */
    private record Step(int kind, int a, int b, List<Integer> open) {
    }

    @Provide
    Arbitrary<List<Step>> steps() {
        var open = Arbitraries.integers().between(0, 6).set().ofMaxSize(6).map(s -> s.stream().sorted().toList());
        return Combinators.combine(Arbitraries.integers().between(0, 6), Arbitraries.integers().between(0, 9),
                Arbitraries.integers().between(-1, 7), open).as(Step::new).list().ofMaxSize(25);
    }

    /** The panes and the active tab after {@code steps}, each followed by a sync, as Lotuspad does. */
    private static Panes.Synced run(List<Step> steps) {
        var p = Panes.ONE;
        List<Integer> open = List.of();
        int active = -1;
        for (var s : steps) {
            var leaves = p.leaves();
            var leaf = leaves.get(s.a() % leaves.size()).id();
            p = switch (s.kind()) {
                case 0 -> p.splitFocused(Axis.ROW);
                case 1 -> p.splitFocused(Axis.COLUMN);
                case 2 -> p.focus(leaf);
                case 3 -> open.contains(s.b()) ? p.show(leaf, s.b()) : p;
                case 4 -> p.drop(s.b());
                case 5 -> p.split() && p.root() instanceof Panes.Split sp ? p.resize(sp.id(), s.b() / 7f) : p;
                default -> p;
            };
            if (s.kind() == 6) {
                open = s.open();
                active = s.b();
            } else {
                active = p.focusedLeaf().shown() >= 0 ? p.focusedLeaf().shown() : active;
            }
            var synced = p.sync(open, active);
            p = synced.panes();
            active = synced.active();
        }
        return new Panes.Synced(p, active);
    }

    private static List<Integer> openOf(List<Step> steps) {
        List<Integer> open = List.of();
        for (var s : steps) {
            if (s.kind() == 6) {
                open = s.open();
            }
        }
        return open;
    }

    /**
     * Law: after a sync every open tab is in a pane, every pane holds only open tabs in the tab order and shows
     * one of them, no pane is empty but a lone one, and the focused pane shows the active tab.
     */
    @Property(tries = 1000)
    void syncedPanesHoldTheOpenTabs(@ForAll("steps") List<Step> steps) {
        var s = run(steps);
        var open = openOf(steps);
        var p = s.panes();
        var held = new HashSet<Integer>();
        for (var l : p.leaves()) {
            held.addAll(l.tabs());
            assertThat(open).containsAll(l.tabs());
            assertThat(l.tabs()).isEqualTo(open.stream().filter(l.tabs()::contains).toList());
            if (l.tabs().isEmpty()) {
                assertThat(p.leaves()).hasSize(1);
                assertThat(l.shown()).isEqualTo(-1);
            } else {
                assertThat(l.tabs()).contains(l.shown());
            }
        }
        assertThat(held).containsExactlyInAnyOrderElementsOf(open);
        assertThat(p.leaf(p.focused())).isPresent();
        assertThat(p.focusedLeaf().shown()).isEqualTo(s.active());
        var ids = new ArrayList<Integer>();
        p.leaves().forEach(l -> ids.add(l.id()));
        assertThat(ids).doesNotHaveDuplicates();
    }

    /** Law: syncing again changes nothing. */
    @Property(tries = 1000)
    void syncIsIdempotent(@ForAll("steps") List<Step> steps) {
        var s = run(steps);
        assertThat(s.panes().sync(openOf(steps), s.active())).isEqualTo(s);
    }

    /** Law: a tab dropped from one pane while another holds it stays open in that one. */
    @Property(tries = 500)
    void droppingATabAnotherPaneHoldsKeepsItThere(@ForAll("steps") List<Step> steps) {
        var s = run(steps);
        var p = s.panes();
        int here = p.focusedLeaf().id();
        for (var doc : p.focusedLeaf().tabs()) {
            if (p.holding(doc).size() > 1) {
                var after = p.drop(doc);
                assertThat(after.holding(doc)).isNotEmpty();
                after.leaf(here).ifPresent(l -> assertThat(l.tabs()).doesNotContain(doc)); // or the pane went
            }
        }
    }

    @Example
    void closingTheFocusedPanesTabShowsItsNeighbourNotAnotherPanes() {
        // left pane: 1 2, right pane: 3 (focused, showing 3)
        var p = new Panes(new Panes.Split(9, Axis.ROW, 0.5f, new Panes.Leaf(1, List.of(1, 2), 2),
                new Panes.Leaf(2, List.of(3, 4), 3)), 2);
        var s = p.sync(List.of(1, 2, 4), 2); // tab 3 closed; the model's own pick was 2, in the other pane
        assertThat(s.active()).isEqualTo(4);
        assertThat(s.panes().leaf(1).orElseThrow().tabs()).containsExactly(1, 2);
        // the right pane's last tab closed: it goes, and the left one takes the focus and the room
        var gone = s.panes().sync(List.of(1, 2), 1);
        assertThat(gone.panes().split()).isFalse();
        assertThat(gone.panes().focusedLeaf().id()).isEqualTo(1);
        assertThat(gone.active()).isEqualTo(2);
        // a tab replaced in its place (a preview tab) is not a close: the new one is shown
        assertThat(p.sync(List.of(1, 2, 5, 4), 5).active()).isEqualTo(5);
        // a resize keeps each side at least a tenth
        assertThat(((Panes.Split) p.resize(9, 0.99f).root()).ratio()).isEqualTo(0.9f);
    }

    /**
     * Law: moving a tab onto another keeps the same tabs, puts it beside the one it was dropped on (after it when
     * it came from before), and leaves the others in their order.
     */
    @Property(tries = 1000)
    void aMovedTabLandsBesideTheOneItWasDroppedOn(@ForAll("orders") List<Integer> tabs, @ForAll int i, @ForAll int j) {
        if (tabs.isEmpty()) {
            return;
        }
        int doc = tabs.get(Math.floorMod(i, tabs.size()));
        int onto = tabs.get(Math.floorMod(j, tabs.size()));
        var after = Panes.moved(tabs, Integer::intValue, doc, onto);
        assertThat(after).containsExactlyInAnyOrderElementsOf(tabs);
        var others = tabs.stream().filter(t -> t != doc).toList();
        assertThat(after.stream().filter(t -> t != doc).toList()).isEqualTo(others);
        if (doc != onto) {
            int expected = after.indexOf(onto) + (tabs.indexOf(doc) < tabs.indexOf(onto) ? 1 : -1);
            assertThat(after.indexOf(doc)).isEqualTo(expected);
        } else {
            assertThat(after).isEqualTo(tabs);
        }
    }

    @Provide
    Arbitrary<List<Integer>> orders() {
        return Arbitraries.integers().between(0, 30).set().ofMaxSize(8).map(ArrayList::new).map(l -> {
            java.util.Collections.shuffle(l, new java.util.Random(l.size()));
            return (List<Integer>) l;
        });
    }

    /** Law: the key of a tab's pill reads back as that pane and tab, the innermost key winning. */
    @Property
    void aTabsKeyReadsBack(@ForAll("steps") List<Step> steps, @ForAll @net.jqwik.api.constraints.IntRange(min = 0, max = 1_000_000) int doc) {
        var p = run(steps).panes();
        for (var l : p.leaves()) {
            var over = List.<Object>of(Panes.tabKey(l.id(), doc), "pane-" + p.leaves().getFirst().id(), 42);
            assertThat(p.landing(over)).contains(new Panes.Landing(l.id(), java.util.Optional.of(doc)));
            assertThat(p.landing(List.of("x", "pane-" + l.id()))).contains(new Panes.Landing(l.id(),
                    java.util.Optional.empty()));
        }
        assertThat(p.landing(List.of("tab-x-1", "pane-999", "tab-999-1"))).isEmpty();
    }

    // ---- drag to split ------------------------------------------------------------------------------

    /** Law: a zone's key reads back as that pane and zone, the innermost key winning; other keys are no zone. */
    @Property
    void aZonesKeyReadsBack(@ForAll("steps") List<Step> steps) {
        var p = run(steps).panes();
        for (var l : p.leaves()) {
            for (var z : Panes.Zone.values()) {
                var over = List.<Object>of(Panes.zoneKey(l.id(), z), "pane-" + l.id(), Panes.zoneKey(l.id(), Panes.Zone.CENTER));
                assertThat(p.zoneAt(over)).contains(new Panes.Target(l.id(), z));
            }
        }
        assertThat(p.zoneAt(List.of("drop-999-left", "drop-x-left", "drop-0-middle", "pane-0", 7))).isEmpty();
    }

    /**
     * Law: a tab dropped on an edge of a pane makes one more pane, on that side of it and along that edge's axis,
     * holding and showing the tab alone and focused; the pane split keeps its tabs and every other pane is as it was.
     * Taking the tab out of the pane it came from and syncing keeps it open, in the new pane.
     */
    @Property(tries = 1000)
    void aTabDroppedOnAnEdgeGetsAPaneOnThatSide(@ForAll("steps") List<Step> steps,
                                                @ForAll @net.jqwik.api.constraints.IntRange(min = 0, max = 9) int pick,
                                                @ForAll Panes.Zone zone) {
        var s = run(steps);
        var p = s.panes();
        var open = openOf(steps);
        if (zone == Panes.Zone.CENTER || open.isEmpty()) {
            return;
        }
        var leaves = p.leaves();
        var at = leaves.get(pick % leaves.size());
        var from = p.focusedLeaf();
        if (from.tabs().isEmpty()) {
            return;
        }
        int doc = from.shown();
        var target = new Panes.Target(at.id(), zone);
        if (!p.moves(from.id(), doc, target)) {
            assertThat(at.id()).isEqualTo(from.id());
            assertThat(from.tabs()).containsExactly(doc);
            return;
        }
        var split = p.splitAt(at.id(), zone, doc);
        var after = split.leaves();
        assertThat(after).hasSize(leaves.size() + 1);
        var fresh = split.focusedLeaf();
        assertThat(fresh.tabs()).containsExactly(doc);
        assertThat(fresh.shown()).isEqualTo(doc);
        int i = after.indexOf(fresh);
        assertThat(after.get(zone == Panes.Zone.LEFT || zone == Panes.Zone.TOP ? i + 1 : i - 1)).isEqualTo(at);
        assertThat(after.stream().filter(l -> l != fresh).toList()).isEqualTo(leaves);
        var parent = parentOf(split.root(), fresh.id()).orElseThrow();
        assertThat(parent.axis()).isEqualTo(zone.axis());
        var moved = split.dropFrom(from.id(), doc).focus(fresh.id());
        var synced = moved.sync(open, doc);
        assertThat(synced.panes().holding(doc)).isNotEmpty();
        assertThat(synced.active()).isEqualTo(doc);
        assertThat(synced.panes().focusedLeaf().id()).isEqualTo(fresh.id());
    }

    /**
     * Law: the holder of some tabs is another pane than the one left out, holding one of them; it shows one of them
     * when some other pane does, and comes first in the panes' order among those that qualify; there is none only
     * when no other pane holds any of them.
     */
    @Property(tries = 1000)
    void theHolderOfATabIsTheFirstOtherPaneThatShowsElseHoldsIt(@ForAll("steps") List<Step> steps,
                                                                @ForAll("orders") List<Integer> docs,
                                                                @ForAll @net.jqwik.api.constraints.IntRange(min = 0, max = 9) int pick) {
        var p = run(steps).panes();
        int except = p.leaves().get(pick % p.leaves().size()).id();
        var others = p.leaves().stream().filter(l -> l.id() != except).toList();
        var holding = others.stream().filter(l -> l.tabs().stream().anyMatch(docs::contains)).toList();
        var showing = holding.stream().filter(l -> docs.contains(l.shown())).toList();
        var found = p.holder(docs, except);
        assertThat(found.isPresent()).isEqualTo(!holding.isEmpty());
        found.ifPresent(l -> assertThat(l).isEqualTo(showing.isEmpty() ? holding.getFirst() : showing.getFirst()));
    }

    /** The split whose child is the leaf {@code id}. */
    private static java.util.Optional<Panes.Split> parentOf(Panes.Pane p, int id) {
        if (!(p instanceof Panes.Split s)) {
            return java.util.Optional.empty();
        }
        if (s.first().id() == id || s.second().id() == id) {
            return java.util.Optional.of(s);
        }
        return parentOf(s.first(), id).or(() -> parentOf(s.second(), id));
    }

    /** Law: the middle of a pane moves a tab only into another pane, and nothing happens on a pane there is not. */
    @Property
    void theMiddleMovesOnlyToAnotherPane(@ForAll("steps") List<Step> steps, @ForAll int doc) {
        var p = run(steps).panes();
        for (var l : p.leaves()) {
            for (var other : p.leaves()) {
                assertThat(p.moves(l.id(), doc, new Panes.Target(other.id(), Panes.Zone.CENTER)))
                        .isEqualTo(l.id() != other.id());
            }
            assertThat(p.moves(l.id(), doc, new Panes.Target(-5, Panes.Zone.LEFT))).isFalse();
            assertThat(p.splitAt(-5, Panes.Zone.LEFT, doc)).isEqualTo(p);
            assertThat(p.splitAt(l.id(), Panes.Zone.CENTER, doc)).isEqualTo(p);
        }
    }

    // ---- in the app -------------------------------------------------------------------------------

    /** The middle of the node keyed {@code key}, as laid out. */
    private static lotus.core.Point at(Headless<Pad.Model, Pad.Msg> app, Object key) {
        var box = find(app.measured().root(), key).orElseThrow(() -> new AssertionError("no node keyed " + key));
        var b = box.bounds();
        return lotus.core.Point.of(b.x() + b.width() / 2, b.y() + b.height() / 2);
    }

    private static java.util.Optional<lotus.core.LayoutBox<Pad.Msg>> find(lotus.core.LayoutBox<Pad.Msg> box, Object key) {
        if (box.node() instanceof lotus.api.Node.Keyed<Pad.Msg> k && k.key().value().equals(key)) {
            return java.util.Optional.of(box);
        }
        for (var c : box.children()) {
            var f = find(c, key);
            if (f.isPresent()) {
                return f;
            }
        }
        return java.util.Optional.empty();
    }

    @Example
    void draggingATabReordersItAndMovesItToAnotherPane() {
        var app = pad().doubleClick("a.txt").settle().doubleClick("b.txt").settle();
        int a = app.state().docs().get(0).id();
        int b = app.state().docs().get(1).id();
        int leaf = app.state().panes().focusedLeaf().id();
        // b dragged onto a in the title bar: b comes first
        var from = at(app, Panes.tabKey(leaf, b));
        var to = at(app, Panes.tabKey(leaf, a));
        app.feedDrag(from.x(), from.y(), to.x(), to.y()).settle();
        assertThat(app.state().docs()).extracting(Pad.Tab::id).containsExactly(b, a);
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(b);
        // a short move is a press: a is shown
        var pa = at(app, Panes.tabKey(leaf, a));
        app.feedDrag(pa.x(), pa.y(), pa.x() + 2, pa.y()).settle();
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(a);
        assertThat(app.state().docs()).extracting(Pad.Tab::id).containsExactly(b, a);

        // split, then drag b from the right pane onto the left pane's text: it moves there
        app.send(new Pad.Show(0)).key("mod-backslash").settle();
        var p = app.state().panes();
        int left = p.leaves().get(0).id();
        int right = p.leaves().get(1).id();
        app.send(new Panes.In(right, new Pad.Show(1))).settle(); // the right pane shows a too
        assertThat(app.state().panes().leaf(right).orElseThrow().tabs()).containsExactly(b, a);
        var tab = at(app, Panes.tabKey(right, a));
        var pane = at(app, "pane-" + left);
        app.feedDrag(tab.x(), tab.y(), pane.x(), pane.y() + 200).settle();
        p = app.state().panes();
        assertThat(p.leaf(right).orElseThrow().tabs()).containsExactly(b);
        assertThat(p.leaf(left).orElseThrow().tabs()).containsExactly(b, a);
        assertThat(p.focused()).isEqualTo(left);
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(a);
        // the right pane's last tab dragged away: the pane goes
        var last = at(app, Panes.tabKey(right, b));
        var onto = at(app, Panes.tabKey(left, a));
        app.feedDrag(last.x(), last.y(), onto.x(), onto.y()).settle();
        assertThat(app.state().panes().split()).isFalse();
        assertThat(app.state().docs()).extracting(Pad.Tab::id).containsExactly(a, b);
    }


    /**
     * Drag to split: a tab dragged over the editor shows where it would land, and dropped on the right edge it gets a
     * pane of its own there; a tab of the left pane dropped on the bottom of the right one gets a pane under it; a
     * tab dropped back on the middle of its own pane, or on the edge of a pane it is the only tab of, changes nothing.
     */
    @Example
    void draggingATabToAnEdgeSplitsThePane() {
        var app = pad().doubleClick("a.txt").settle().doubleClick("b.txt").settle();
        int a = app.state().docs().get(0).id();
        int b = app.state().docs().get(1).id();
        int leaf = app.state().panes().focusedLeaf().id();
        var from = at(app, Panes.tabKey(leaf, b));
        app.down(from.x(), from.y()).hover(from.x(), from.y() + 20).settle(); // past the slop: a drag
        assertThat(app.state().panes().drop()).isPresent();
        var right = at(app, Panes.zoneKey(leaf, Panes.Zone.RIGHT));
        app.hover(right.x(), right.y()).settle();
        assertThat(app.state().panes().drop().flatMap(Panes.Drop::target))
                .contains(new Panes.Target(leaf, Panes.Zone.RIGHT));
        assertThat(app.dump()).contains(Panes.zoneKey(leaf, Panes.Zone.LEFT));
        app.up(right.x(), right.y()).settle();
        var p = app.state().panes();
        assertThat(p.drop()).isEmpty();
        assertThat(p.leaves()).hasSize(2);
        assertThat(p.leaves().get(0).tabs()).containsExactly(a);
        assertThat(p.leaves().get(1).tabs()).containsExactly(b);
        assertThat(p.focusedLeaf()).isEqualTo(p.leaves().get(1));
        assertThat(((Panes.Split) p.root()).axis()).isEqualTo(Axis.ROW);
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(b);
        assertThat(app.dump()).doesNotContain("drop-");

        // a, the left pane's only tab, on the bottom of the right pane: the left pane goes, b is above a
        int left = p.leaves().get(0).id();
        int rightPane = p.leaves().get(1).id();
        var tab = at(app, Panes.tabKey(left, a));
        app.down(tab.x(), tab.y()).hover(tab.x(), tab.y() + 20).settle();
        var bottom = at(app, Panes.zoneKey(rightPane, Panes.Zone.BOTTOM));
        app.hover(bottom.x(), bottom.y()).settle().up(bottom.x(), bottom.y()).settle();
        p = app.state().panes();
        assertThat(p.leaves()).hasSize(2);
        assertThat(((Panes.Split) p.root()).axis()).isEqualTo(Axis.COLUMN);
        assertThat(p.leaves().get(0).tabs()).containsExactly(b);
        assertThat(p.leaves().get(1).tabs()).containsExactly(a);

        // b, alone in its pane, on its own pane's edge: nothing to split, and nothing is shown as a landing
        int top = p.leaves().get(0).id();
        var own = at(app, Panes.tabKey(top, b));
        app.down(own.x(), own.y()).hover(own.x(), own.y() + 20).settle();
        var edge = at(app, Panes.zoneKey(top, Panes.Zone.LEFT));
        app.hover(edge.x(), edge.y()).settle();
        assertThat(app.state().panes().drop().flatMap(Panes.Drop::target)).isEmpty();
        app.up(edge.x(), edge.y()).settle();
        assertThat(app.state().panes().root()).isEqualTo(p.root());
    }

    /**
     * While a tab is dragged its pill follows the pointer (the arrow, not resize arrows) and where it would land shows:
     * over another pane's tab a bar on the side it takes that tab's place from and the pane lit, over the empty end of
     * a strip a bar after its last tab; dropped, it lands there.
     */
    @Example
    void aDraggedTabFollowsThePointerAndShowsWhereItWouldLand() throws IOException {
        Files.writeString(root.resolve("c.txt"), "gamma\n");
        var app = pad().doubleClick("a.txt").settle().doubleClick("b.txt").settle();
        int leaf = app.state().panes().focusedLeaf().id();
        int a = app.state().docs().get(0).id();
        int b = app.state().docs().get(1).id();
        var tabB = at(app, Panes.tabKey(leaf, b));
        app.down(tabB.x(), tabB.y()).hover(tabB.x(), tabB.y() + 20).settle();
        var right = at(app, Panes.zoneKey(leaf, Panes.Zone.RIGHT));
        app.hover(right.x(), right.y()).settle().up(right.x(), right.y()).settle(); // a | b
        int left = app.state().panes().leaves().get(0).id();
        int other = app.state().panes().leaves().get(1).id();
        app.send(new Panes.Focus(other)).settle().doubleClick("c.txt").settle(); // a | b c

        var tabA = at(app, Panes.tabKey(left, a));
        app.down(tabA.x(), tabA.y()).hover(tabA.x() + 30, tabA.y() + 10).settle();
        assertThat(app.cursor()).as("a tab moves; nothing is resized").isEqualTo(lotus.api.Cursor.ARROW);
        var onB = at(app, Panes.tabKey(other, b));
        app.hover(onB.x(), onB.y()).settle();
        var drop = app.state().panes().drop().orElseThrow();
        assertThat(drop.strip()).contains(new Panes.Landing(other, java.util.Optional.of(b)));
        assertThat(drop.x()).isEqualTo(onB.x());
        var dump = app.dump();
        assertThat(dump).as("the pill follows the pointer").contains("key=drag");
        assertThat(dump).contains("key=" + Panes.tabKey(other, b));
        var c = app.state().docs().stream().filter(d -> d.name().equals("c.txt")).findFirst().orElseThrow().id();
        var strip = at(app, Panes.tabKey(other, c));
        app.hover(strip.x() + 160, strip.y()).settle(); // past the last tab, on the strip
        assertThat(app.state().panes().drop().orElseThrow().strip()).contains(new Panes.Landing(other, java.util.Optional.empty()));
        assertThat(app.dump()).contains("key=drop-end");
        app.hover(onB.x(), onB.y()).settle().up(onB.x(), onB.y()).settle();
        assertThat(app.state().panes().drop()).isEmpty();
        assertThat(app.dump()).doesNotContain("key=drag").doesNotContain("key=drop-end");
        assertThat(app.state().panes().leaves()).hasSize(1);
        assertThat(app.state().panes().focusedLeaf().tabs()).as("a came from before b: after it").containsExactly(b, a, c);
    }

    /** Law: the bar's side is where the move puts the tab: just after the tab it lands on, or just before it. */
    @Property
    void theBarIsOnTheSideTheTabLandsOn(@ForAll("orders") List<Integer> tabs, @ForAll int i, @ForAll int j) {
        if (tabs.size() < 2) {
            return;
        }
        int doc = tabs.get(Math.floorMod(i, tabs.size()));
        int onto = tabs.get(Math.floorMod(j, tabs.size()));
        if (doc == onto) {
            return;
        }
        var out = Panes.moved(tabs, x -> x, doc, onto);
        int at = out.indexOf(doc);
        int there = out.indexOf(onto);
        assertThat(at).isEqualTo(Panes.after(tabs, x -> x, doc, onto) ? there + 1 : there - 1);
    }

    /**
     * Law: a tab lands in a tab strip when the place is another tab, or another pane; never on itself, nor on its own
     * pane's strip with no tab named.
     */
    @Property
    void aTabLandsBeforeAnotherTabOrInAnotherPane(@ForAll("steps") List<Step> steps, @ForAll int doc, @ForAll int before,
                                                  @ForAll boolean named) {
        var p = run(steps).panes();
        for (var from : p.leaves()) {
            for (var to : p.leaves()) {
                var landing = new Panes.Landing(to.id(), named ? java.util.Optional.of(before) : java.util.Optional.empty());
                boolean expected = !(named && before == doc) && (to.id() != from.id() || named);
                assertThat(p.lands(from.id(), doc, landing)).isEqualTo(expected);
            }
        }
        assertThat(p.lands(p.focusedLeaf().id(), doc, new Panes.Landing(-7, java.util.Optional.empty()))).isFalse();
    }

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("panes").toAbsolutePath().normalize();
        Files.writeString(root.resolve("a.txt"), "alpha\n");
        Files.writeString(root.resolve("b.txt"), "beta\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var files = Files.walk(root)) {
            for (var p : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        return Headless.start(Lotuspad.program(root, Theme.light()), Size.of(1200, 800), TextMeasurer.monospace(),
                Platform.MAC).send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    @Example
    void splittingShowsTheFileTwiceAndEachPaneKeepsItsOwnTabs() {
        var app = pad().doubleClick("a.txt").settle();
        int a = app.state().tab().orElseThrow().id();
        app.key("mod-backslash").settle();
        var p = app.state().panes();
        assertThat(p.leaves()).hasSize(2);
        assertThat(p.focusedLeaf()).isEqualTo(p.leaves().get(1));
        assertThat(p.leaves()).allSatisfy(l -> assertThat(l.tabs()).containsExactly(a));
        var dump = app.dump();
        assertThat(dump).contains("doc-" + p.leaves().get(0).id() + "-" + a, "doc-" + p.leaves().get(1).id() + "-" + a,
                "onDrag(ROW)");

        // a file opened goes to the focused pane only
        app.doubleClick("b.txt").settle();
        int b = app.state().tab().orElseThrow().id();
        p = app.state().panes();
        assertThat(p.leaves().get(0).tabs()).containsExactly(a);
        assertThat(p.leaves().get(1).tabs()).containsExactly(a, b);
        assertThat(p.leaves().get(1).shown()).isEqualTo(b);

        // typing in the pane that is not focused focuses it and edits its file
        int left = p.leaves().get(0).id();
        app.send(new Panes.In(left, Pad.Edit.of("alpha!\n"))).settle();
        assertThat(app.state().panes().focused()).isEqualTo(left);
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("alpha!\n");
        TestKeys.press(app, "view.next-pane").settle();
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(b);
        app.key("ctrl-tab").settle(); // cycles through this pane's tabs
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(a);

        // closing a, which the left pane also shows, leaves it open there
        app.key("mod-w").settle();
        assertThat(app.state().docs()).hasSize(2);
        assertThat(app.state().panes().focusedLeaf().tabs()).containsExactly(b);
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(b);

        // dragging the divider gives the left pane a quarter of the room, or half of a room too small to give less
        var split = (Panes.Split) app.state().panes().root();
        app.send(new Panes.Resize(split.id(), Axis.ROW, new Drag(Drag.Phase.MOVE, 0, 0, 150, 0,
                new Drag.Room(100, 0, 200, 600)))).settle();
        assertThat(((Panes.Split) app.state().panes().root()).ratio()).as("each pane keeps its least").isEqualTo(0.5f);
        app.send(new Panes.Resize(split.id(), Axis.ROW, new Drag(Drag.Phase.MOVE, 0, 0, 300, 0,
                new Drag.Room(100, 0, 800, 600)))).settle();
        assertThat(((Panes.Split) app.state().panes().root()).ratio()).isEqualTo(0.25f);

        // closing the pane closes b, which no other pane shows, and the left pane takes the room
        app.key("ctrl-alt-backslash").settle();
        assertThat(app.state().panes().split()).isFalse();
        assertThat(app.state().docs()).extracting(Pad.Tab::id).containsExactly(a);
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(a);
        assertThat(app.dump()).contains("doc-" + a).doesNotContain("onDrag(ROW)=");
    }

    @Example
    void aPaneWithUnsavedChangesIsNotClosed() {
        var app = pad().doubleClick("a.txt").settle();
        TestKeys.press(app, "view.split-down").settle();
        app.doubleClick("b.txt").settle();
        app.type("x").settle();
        app.key("ctrl-alt-backslash").settle();
        assertThat(app.state().panes().split()).isTrue();
        assertThat(app.dump()).contains("Unsaved changes in this pane");
    }

    @net.jqwik.api.Property
    void aDraggedDividerKeepsBothPanesTheirLeastOrHalfEach(
            @net.jqwik.api.ForAll @net.jqwik.api.constraints.FloatRange(min = -2, max = 3) float ratio,
            @net.jqwik.api.ForAll @net.jqwik.api.constraints.FloatRange(min = 0, max = 3000) float size) {
        float r = Panes.clampRatio(ratio, size);
        if (size > 0) {
            float least = Math.min(Panes.PANE_MIN, size / 2);
            assertThat(r * size).isGreaterThanOrEqualTo(least - 0.01f);
            assertThat((1 - r) * size).isGreaterThanOrEqualTo(least - 0.01f);
        }
        assertThat(r).isBetween(0f, 1f);
        assertThat(Panes.clampRatio(r, size)).as("clamping twice is clamping once").isEqualTo(r);
        if (ratio >= 0.5f && ratio <= 1) {
            assertThat(r).as("monotone").isGreaterThanOrEqualTo(Panes.clampRatio(0.5f, size));
        }
    }
}
