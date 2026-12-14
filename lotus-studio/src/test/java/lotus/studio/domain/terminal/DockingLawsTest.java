package lotus.studio.domain.terminal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import lotus.api.Drag;
import lotus.api.Platform;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Terminals move between the panel and the editor area: a terminal is docked exactly when the
 * editor has its tab, moving it there and back leaves it shown in the panel, and a drag that ends
 * over neither place moves nothing.
 */
class DockingLawsTest {

  private static Studio withShells(int n) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var t = s.terminals();
    for (int i = 0; i < n; i++) {
      t = TerminalRules.started(t, "shell " + i, Optional.empty(), Optional.empty());
    }
    return s.terminals(t);
  }

  private static void dockedMeansATab(Studio s) {
    var tabs =
        s.editors().tabs().stream()
            .filter(t -> t instanceof Tab.Term)
            .map(t -> ((Tab.Term) t).id())
            .toList();
    assertThat(s.terminals().docked()).containsExactlyInAnyOrderElementsOf(tabs);
  }

  private static Drag drag(Drag.Phase phase, List<Object> over) {
    return new Drag(phase, 10, 0, 100, 100, Drag.Room.NONE, over);
  }

  @Property
  void toTheEditorAndBackLeavesItShownInThePanel(@ForAll @IntRange(min = 1, max = 4) int n) {
    var s = withShells(n);
    var id = s.terminals().tabs().getFirst().id();
    var there = Docking.toEditor(s, id);
    dockedMeansATab(there);
    assertThat(there.editors().current()).contains(Tab.Term.of(id));
    assertThat(there.terminals().panel()).extracting(TermTab::id).doesNotContain(id);
    var back = Docking.toPanel(there, id, Optional.empty());
    dockedMeansATab(back);
    assertThat(back.terminals().shown().map(TermTab::id)).contains(id);
    assertThat(back.terminals().open()).isTrue();
    assertThat(back.terminals().tabs()).hasSize(n);
  }

  @Example
  void closingTheEditorTabStopsTheTerminalAndKeptIsIdempotent() {
    var s = Docking.toEditor(withShells(2), 1);
    var closed = s.editors(EditorRules.close(s.editors(), TermPaths.path(1)));
    var kept = Docking.kept(closed);
    assertThat(kept.closed()).containsExactly(1);
    dockedMeansATab(kept.state());
    var again = Docking.kept(kept.state());
    assertThat(again.closed()).isEmpty();
    assertThat(again.state()).isSameAs(kept.state());
  }

  @Example
  void aTerminalThatEndsTakesItsEditorTabWithIt() {
    var s = Docking.toEditor(withShells(2), 2);
    var ended = s.terminals(TerminalRules.without(s.terminals(), 2));
    var kept = Docking.kept(ended);
    assertThat(kept.closed()).isEmpty();
    assertThat(kept.state().editors().tab(TermPaths.path(2))).isEmpty();
    dockedMeansATab(kept.state());
  }

  @Example
  void aDragOntoAnotherPillReordersAndOneOverNothingMovesNothing() {
    var s = withShells(3);
    var moving = Docking.dragged(s, 1, drag(Drag.Phase.MOVE, List.of(new Terminals.PillKey(3))));
    assertThat(moving.terminals().drop()).contains(new Terminals.Drop(1, Optional.of(3)));
    var landed =
        Docking.dragged(moving, 1, drag(Drag.Phase.END, List.of(new Terminals.PillKey(3))));
    assertThat(landed.terminals().tabs()).extracting(TermTab::id).containsExactly(2, 3, 1);
    assertThat(landed.terminals().drop()).isEmpty();
    var nowhere = Docking.dragged(s, 1, drag(Drag.Phase.END, List.of()));
    assertThat(nowhere.terminals().tabs()).isEqualTo(s.terminals().tabs());
    assertThat(nowhere.terminals().docked()).isEmpty();
  }

  @Example
  void aDragOntoAPanesStripDocksItThereAndBackOntoThePanelUndocksIt() {
    var s = withShells(2);
    var leaf = s.editors().panes().focusedLeaf().id();
    var strip = List.<Object>of(new Panes.StripKey(leaf));
    var marked = Docking.dragged(s, 2, drag(Drag.Phase.MOVE, strip));
    assertThat(marked.editors().panes().drop()).isPresent();
    var docked = Docking.dragged(marked, 2, drag(Drag.Phase.END, strip));
    dockedMeansATab(docked);
    assertThat(docked.terminals().docked()).containsExactly(2);
    assertThat(docked.editors().panes().drop()).isEmpty();
    assertThat(docked.editors().panes().leaf(leaf).orElseThrow().tabs())
        .contains(TermPaths.path(2));

    var back =
        Docking.draggedFromEditor(
                docked, TermPaths.path(2), drag(Drag.Phase.END, List.of(new Terminals.PillKey(1))))
            .orElseThrow();
    dockedMeansATab(back);
    assertThat(back.terminals().docked()).isEmpty();
    assertThat(back.terminals().tabs()).extracting(TermTab::id).containsExactly(2, 1);
    assertThat(back.terminals().shown().map(TermTab::id)).contains(2);
    assertThat(
            Docking.draggedFromEditor(
                docked, TermPaths.path(2), drag(Drag.Phase.END, List.of(new Panes.StripKey(leaf)))))
        .isEmpty();
  }
}
