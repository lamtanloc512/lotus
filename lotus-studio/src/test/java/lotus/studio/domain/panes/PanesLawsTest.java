package lotus.studio.domain.panes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lotus.api.Axis;
import lotus.api.Drag;
import lotus.api.Rope;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Panes;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The panes' laws, over editors made by random runs of what the user does: open, show, close,
 * split, focus, close in a pane, close a pane, drag a tab onto an edge or a strip, drag a divider;
 * each step followed by {@link PanesRules#settle}, as the reaction does.
 */
class PanesLawsTest {

  private static final List<Path> FILES =
      List.of(Path.of("/p/a"), Path.of("/p/b"), Path.of("/p/c"), Path.of("/p/d"), Path.of("/p/e"));

  /** One thing the user does: its kind and two numbers it picks with. */
  record Step(int kind, int x, int y) {}

  @Provide
  Arbitrary<List<Step>> runs() {
    return Combinators.combine(
            Arbitraries.integers().between(0, 9),
            Arbitraries.integers().between(0, 20),
            Arbitraries.integers().between(0, 20))
        .as(Step::new)
        .list()
        .ofMaxSize(30);
  }

  private static Editors run(List<Step> steps) {
    var e = Editors.NONE;
    for (var step : steps) {
      e = PanesRules.settle(apply(e, step));
    }
    return e;
  }

  private static Editors apply(Editors e, Step s) {
    var file = FILES.get(s.x() % FILES.size());
    var p = e.panes();
    var leaves = p.leaves();
    var leaf = leaves.get(s.y() % leaves.size()).id();
    return switch (s.kind()) {
      case 0, 1 -> EditorRules.opened(e, file, new Contents.Text(Rope.of("x"), "\n", "UTF-8"));
      case 2 -> EditorRules.show(e, file);
      case 3 -> EditorRules.close(e, file);
      case 4 ->
          e.current().isEmpty()
              ? e
              : PanesRules.focused(e, p.splitFocused(s.y() % 2 == 0 ? Axis.ROW : Axis.COLUMN));
      case 5 -> PanesRules.focused(e, p.focus(leaf));
      case 6 -> PanesRules.closeIn(e, leaf, file).orElse(e);
      case 7 -> PanesRules.closePane(e, leaf);
      case 8 ->
          PanesRules.dragged(
              e,
              p.focusedLeaf().id(),
              file,
              drag(
                  List.of(
                      s.y() % 3 == 0
                          ? new Panes.TabKey(leaf, FILES.get(s.y() % FILES.size()))
                          : new Panes.Target(leaf, Panes.Zone.values()[s.y() % 5]))));
      default ->
          p.splits().isEmpty() ? e : e.panes(p.resize(p.splits().getFirst().id(), s.y() / 20f));
    };
  }

  private static Drag drag(List<Object> over) {
    return new Drag(Drag.Phase.END, 0, 0, 0, 0, Drag.Room.NONE, over);
  }

  /** Law: settling twice settles once. */
  @Property
  void settleIsIdempotent(@ForAll("runs") List<Step> steps) {
    var e = run(steps);
    assertThat(PanesRules.settle(e)).isEqualTo(e);
  }

  /**
   * Law: after settling every open file is in a pane, every pane holds only open files in the tab
   * list's order and shows one it holds, and the file shown is the focused pane's.
   */
  @Property
  void everyOpenFileIsInAPaneAndEveryPaneShowsOneItHolds(@ForAll("runs") List<Step> steps) {
    var e = run(steps);
    var open = e.tabs().stream().map(t -> t.file()).toList();
    var held = new HashSet<Path>();
    for (var l : e.panes().leaves()) {
      held.addAll(l.tabs());
      assertThat(open).containsAll(l.tabs());
      assertThat(l.tabs()).isEqualTo(open.stream().filter(l.tabs()::contains).toList());
      assertThat(l.shown().isEmpty()).isEqualTo(l.tabs().isEmpty());
      l.shown().ifPresent(f -> assertThat(l.tabs()).contains(f));
    }
    assertThat(held).containsExactlyInAnyOrderElementsOf(open);
    assertThat(e.shown()).isEqualTo(e.panes().focusedLeaf().shown());
    assertThat(e.panes().leaf(e.panes().focused())).isPresent();
  }

  /** Law: no pane is empty unless it is the only one. */
  @Property
  void noEmptyPaneSurvives(@ForAll("runs") List<Step> steps) {
    var p = run(steps).panes();
    if (p.split()) {
      assertThat(p.leaves()).allSatisfy(l -> assertThat(l.tabs()).isNotEmpty());
    }
  }

  /** Law: the panes' rooms tile the area: they add up to all of it and none lies outside. */
  @Property
  void theRoomsTileTheArea(@ForAll("runs") List<Step> steps) {
    var p = run(steps).panes();
    var rooms = p.rooms();
    double area = 0;
    for (var l : p.leaves()) {
      var r = rooms.get(l.id());
      area += r.width() * r.height();
      assertThat(r.x() + r.width()).isLessThanOrEqualTo(1.0001f);
      assertThat(r.y() + r.height()).isLessThanOrEqualTo(1.0001f);
    }
    assertThat(area).isCloseTo(1, offset(1e-4));
  }

  /**
   * Law: splitting keeps the pane split, with its id, its files and the file it shows, and focuses
   * a new pane showing that file.
   */
  @Property
  void splittingKeepsThePaneSplit(@ForAll("runs") List<Step> steps) {
    var e = run(steps);
    if (e.current().isEmpty()) {
      return;
    }
    var before = e.panes().focusedLeaf();
    var after = PanesRules.settle(PanesRules.focused(e, e.panes().splitFocused(Axis.ROW)));
    assertThat(after.panes().leaf(before.id())).contains(before);
    assertThat(after.panes().focused()).isNotEqualTo(before.id());
    assertThat(after.shown()).isEqualTo(before.shown());
    assertThat(after.tabs()).isEqualTo(e.tabs());
  }

  /** Law: closing a tab another pane shows too keeps the file open. */
  @Property
  void closingInOnePaneKeepsAFileAnotherShows(@ForAll("runs") List<Step> steps) {
    var e = run(steps);
    for (var l : e.panes().leaves()) {
      for (var f : l.tabs()) {
        var closed = PanesRules.closeIn(e, l.id(), f);
        assertThat(closed.isPresent()).isEqualTo(e.panes().holding(f).size() > 1);
        closed.ifPresent(c -> {
          var settled = PanesRules.settle(c);
          assertThat(settled.tab(f)).isPresent();
          assertThat(settled.panes().leaf(l.id()).map(x -> x.tabs().contains(f)).orElse(false))
              .isFalse();
        });
      }
    }
  }

  /** Law: closing a pane closes only the files no other pane holds. */
  @Property
  void closingAPaneKeepsWhatOthersHold(@ForAll("runs") List<Step> steps) {
    var e = run(steps);
    for (var l : e.panes().leaves()) {
      var closed = PanesRules.settle(PanesRules.closePane(e, l.id()));
      var only = PanesRules.only(e.panes(), l.id());
      for (var t : e.tabs()) {
        if (!only.contains(t.file()) || !e.panes().split()) {
          assertThat(closed.tab(t.file())).isPresent();
        }
      }
    }
  }

  /** A tab dragged onto the right edge of its own pane, which holds another, splits it. */
  @Example
  void draggingATabToAnEdgeSplitsThePane() {
    var e = run(List.of(new Step(0, 0, 0), new Step(0, 1, 0)));
    var b = FILES.get(1);
    var moved =
        PanesRules.settle(
            PanesRules.dragged(e, 0, b, drag(List.of(new Panes.Target(0, Panes.Zone.RIGHT)))));
    assertThat(moved.panes().leaves()).hasSize(2);
    assertThat(moved.panes().leaves().get(0).tabs()).containsExactly(FILES.get(0));
    assertThat(moved.panes().leaves().get(1).tabs()).containsExactly(b);
    assertThat(moved.shown()).contains(b);
  }

  /** While a tab is dragged the panes say where it would land, and the drop ends with the drag. */
  @Example
  void aDragShowsWhereTheTabWouldLand() {
    var e = run(List.of(new Step(0, 0, 0), new Step(0, 1, 0)));
    var b = FILES.get(1);
    var target = new Panes.Target(0, Panes.Zone.LEFT);
    var moving =
        PanesRules.dragged(
            e, 0, b, new Drag(Drag.Phase.MOVE, 0, 0, 0, 0, Drag.Room.NONE, List.of(target)));
    assertThat(moving.panes().drop().flatMap(Panes.Drop::target)).contains(target);
    var done = PanesRules.dragged(moving, 0, b, drag(List.of()));
    assertThat(done.panes().drop()).isEmpty();
    assertThat(done.panes().split()).isFalse();
  }

  /** A tab dropped on another tab takes its place in the tab list. */
  @Example
  void droppingOnATabReordersTheTabs() {
    var e = run(List.of(new Step(0, 0, 0), new Step(0, 1, 0), new Step(0, 2, 0)));
    var names = new ArrayList<Path>();
    var moved =
        PanesRules.settle(
            PanesRules.dragged(
                e, 0, FILES.get(0), drag(List.of(new Panes.TabKey(0, FILES.get(2))))));
    moved.tabs().forEach(t -> names.add(t.file()));
    assertThat(names).containsExactly(FILES.get(1), FILES.get(2), FILES.get(0));
    assertThat(moved.shown()).contains(FILES.get(0));
    assertThat(Optional.of(moved.panes().leaves().getFirst().tabs())).contains(names);
  }

  @Property
  void cyclingStaysInTheFocusedStripAndComesBack(
      @ForAll("runs") List<Step> steps, @ForAll("deltas") int delta) {
    var e = run(steps);
    var tabs = e.panes().focusedLeaf().tabs();
    var there = PanesRules.cycled(e, delta);
    assertThat(there.isPresent()).isEqualTo(e.panes().focusedLeaf().shown().isPresent());
    there.ifPresent(f -> {
      assertThat(tabs).contains(f);
      var moved = PanesRules.settle(EditorRules.show(e, f));
      assertThat(PanesRules.cycled(moved, -delta)).isEqualTo(e.panes().focusedLeaf().shown());
    });
  }

  @Property
  void cyclingOncePerTabComesBack(@ForAll("runs") List<Step> steps) {
    var e = run(steps);
    var start = e.panes().focusedLeaf().shown();
    var at = e;
    for (int i = 0; i < e.panes().focusedLeaf().tabs().size(); i++) {
      at = PanesRules.settle(EditorRules.show(at, PanesRules.cycled(at, 1).orElseThrow()));
    }
    assertThat(at.panes().focusedLeaf().shown()).isEqualTo(start);
  }

  @Property
  void theNthTabAndPaneAreInRangeOrNone(
      @ForAll("runs") List<Step> steps, @ForAll("deltas") int index) {
    var e = run(steps);
    var tabs = e.panes().focusedLeaf().tabs();
    var leaves = e.panes().leaves();
    assertThat(PanesRules.nth(e, index).isPresent())
        .isEqualTo(index < tabs.size() && index >= -tabs.size());
    assertThat(PanesRules.nth(e, -1))
        .isEqualTo(tabs.isEmpty() ? Optional.empty() : Optional.of(tabs.getLast()));
    assertThat(PanesRules.pane(e, index))
        .isEqualTo(
            index >= 0 && index < leaves.size()
                ? Optional.of(leaves.get(index).id())
                : Optional.empty());
  }

  @Provide
  Arbitrary<Integer> deltas() {
    return Arbitraries.integers().between(-7, 7);
  }
}
