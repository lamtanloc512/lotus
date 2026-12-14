package lotus.studio.domain.terminal;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lotus.api.Drag;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.panes.PanesRules;

/**
 * Terminals moved between the panel and the editor area, by a drag or a command. A terminal is
 * shown in one place: in the panel, or as a {@link Tab.Term} in a pane, its id {@link
 * Terminals#docked}. Pure functions of the state.
 *
 * <p>Laws ({@code DockingLawsTest}): after every rule a terminal is docked exactly when the editor
 * has its tab; moving a terminal to the editor area and back leaves it in the panel, shown; a drag
 * that ends over neither place changes nothing but the drop marks.
 */
public final class Docking {

  private Docking() {}

  /** Where in the panel's strip the keys {@code over} point: onto a pill, or after the last. */
  public static Optional<Terminals.Drop> panelLanding(int id, List<Object> over) {
    for (var key : over) {
      if (key instanceof Terminals.PillKey(var onto)) {
        return Optional.of(new Terminals.Drop(id, Optional.of(onto)));
      }
      if (key instanceof Terminals.StripKey) {
        return Optional.of(new Terminals.Drop(id, Optional.empty()));
      }
    }
    return Optional.empty();
  }

  /**
   * {@code s} while panel tab {@code id} is dragged: until the drag ends the panel's strip or the
   * panes mark where it would land; at its end it lands there, another place in the strip or the
   * editor area.
   */
  public static Studio dragged(Studio s, int id, Drag drag) {
    var p = s.terminals();
    if (p.tab(id).isEmpty() || p.docked().contains(id)) {
      return s;
    }
    var file = TermPaths.path(id);
    var e = s.editors();
    var panes = e.panes();
    var strip = panelLanding(id, drag.over()).filter(d -> !d.onto().equals(Optional.of(id)));
    var zone = panes.zoneAt(drag.over());
    var landing = zone.isPresent() ? Optional.<Panes.Landing>empty() : panes.landing(drag.over());
    if (drag.phase() != Drag.Phase.END) {
      var mark =
          strip.isPresent()
              ? Optional.<Panes.Drop>empty()
              : Optional.of(new Panes.Drop(-1, file, zone, landing));
      return s.terminals(p.drop(strip)).editors(e.panes(panes.dropping(mark)));
    }
    var clean =
        s.terminals(p.drop(Optional.empty())).editors(e.panes(panes.dropping(Optional.empty())));
    if (strip.isPresent()) {
      return clean.terminals(TerminalRules.moved(clean.terminals(), id, strip.get().onto()));
    }
    if (zone.isEmpty() && landing.isEmpty()) {
      return clean;
    }
    var withTab = EditorRules.added(clean.editors(), Tab.Term.of(id));
    var placed = PanesRules.dragged(withTab, -1, file, drag);
    return clean.editors(placed).terminals(TerminalRules.docked(clean.terminals(), id));
  }

  /** {@code s} with panel tab {@code id} shown in the focused pane instead. */
  public static Studio toEditor(Studio s, int id) {
    var p = s.terminals();
    if (p.tab(id).isEmpty() || p.docked().contains(id)) {
      return s;
    }
    return s.editors(EditorRules.added(s.editors(), Tab.Term.of(id)))
        .terminals(TerminalRules.docked(p, id));
  }

  /**
   * {@code s} with docked terminal {@code id} back in the panel, on {@code onto}'s place or last,
   * shown; its editor tab closed, the terminal left running.
   */
  public static Studio toPanel(Studio s, int id, Optional<Integer> onto) {
    var p = s.terminals();
    if (p.tab(id).isEmpty() || !p.docked().contains(id)) {
      return s;
    }
    var e = EditorRules.close(s.editors(), TermPaths.path(id));
    return s.editors(e).terminals(TerminalRules.undocked(p.drop(Optional.empty()), id, onto));
  }

  /**
   * {@code s} while the editor tab of {@code file}, a docked terminal's, is dragged over the
   * panel's strip: until the drag ends the strip marks where it would land, at its end it goes back
   * there. Empty when the pointer is not over the strip, for the panes to take the drag.
   */
  public static Optional<Studio> draggedFromEditor(Studio s, Path file, Drag drag) {
    var id = TermPaths.id(file);
    if (id.isEmpty()) {
      return Optional.empty();
    }
    var landing = panelLanding(id.getAsInt(), drag.over());
    var p = s.terminals();
    if (landing.isEmpty()) {
      return Optional.empty();
    }
    var e = s.editors();
    var calm = s.editors(e.panes(e.panes().dropping(Optional.empty())));
    if (drag.phase() != Drag.Phase.END) {
      return Optional.of(calm.terminals(p.drop(landing)));
    }
    return Optional.of(toPanel(calm, id.getAsInt(), landing.get().onto()));
  }

  /**
   * {@code s} with the docked set in line with the editor's terminal tabs: a docked terminal whose
   * tab was closed is no longer docked and is reported in {@link Kept#closed} (its program is to
   * stop), and a terminal tab whose terminal is gone is closed. Law: idempotent.
   */
  public static Kept kept(Studio s) {
    var p = s.terminals();
    var e = s.editors();
    var open = new HashSet<Integer>();
    for (var tab : e.tabs()) {
      if (tab instanceof Tab.Term t) {
        open.add(t.id());
      }
    }
    var gone = open.stream().filter(id -> p.tab(id).isEmpty()).toList();
    var closed = p.docked().stream().filter(id -> !open.contains(id)).sorted().toList();
    var stray =
        open.stream().filter(id -> p.tab(id).isPresent() && !p.docked().contains(id)).toList();
    if (gone.isEmpty() && closed.isEmpty() && stray.isEmpty()) {
      return new Kept(s, List.of());
    }
    for (var id : gone) {
      e = EditorRules.close(e, TermPaths.path(id));
    }
    var docked = new HashSet<>(p.docked());
    docked.removeAll(closed);
    docked.addAll(stray);
    return new Kept(s.editors(e).terminals(p.docked(docked)), closed);
  }

  /**
   * The state with the docked set in line with the editor's tabs, and the terminals whose editor
   * tab the user closed.
   */
  public record Kept(Studio state, List<Integer> closed) {}
}
