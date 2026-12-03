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

    // ---- in the app -------------------------------------------------------------------------------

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
        app.send(new Panes.In(left, new Pad.Edit("alpha!\n"))).settle();
        assertThat(app.state().panes().focused()).isEqualTo(left);
        assertThat(app.state().doc().orElseThrow().text()).isEqualTo("alpha!\n");
        app.key("ctrl-alt-right").settle();
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(b);
        app.key("ctrl-tab").settle(); // cycles through this pane's tabs
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(a);

        // closing a, which the left pane also shows, leaves it open there
        app.key("mod-w").settle();
        assertThat(app.state().docs()).hasSize(2);
        assertThat(app.state().panes().focusedLeaf().tabs()).containsExactly(b);
        assertThat(app.state().tab().orElseThrow().id()).isEqualTo(b);

        // dragging the divider gives the left pane a quarter of the room
        var split = (Panes.Split) app.state().panes().root();
        app.send(new Panes.Resize(split.id(), Axis.ROW, new Drag(Drag.Phase.MOVE, 0, 0, 150, 0,
                new Drag.Room(100, 0, 200, 600)))).settle();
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
        app.key("mod-shift-backslash").settle();
        app.doubleClick("b.txt").settle();
        app.type("x").settle();
        app.key("ctrl-alt-backslash").settle();
        assertThat(app.state().panes().split()).isTrue();
        assertThat(app.dump()).contains("Unsaved changes in this pane");
    }
}
