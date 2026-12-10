package lotus.studio.domain.terminal;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The terminal panel under the editor: its tabs, the one shown, and its height. Value type.
 *
 * <p>Laws ({@code TerminalRulesTest}): tab ids are distinct and below {@code nextId}; {@code
 * active} is a tab's id, or -1 with no tabs; the panel is closed with no tabs; {@code height} is
 * within {@code [MIN, MAX]}.
 *
 * @param open whether it is shown
 * @param tabs the terminals, in order
 * @param active the shown tab's id, -1 with none
 * @param nextId the id the next tab gets
 * @param height the panel's height
 * @param grab the height when a drag of its edge began, while one goes on
 */
public record Terminals(
    boolean open, List<TermTab> tabs, int active, int nextId, float height, Optional<Float> grab) {

  /** The panel's height at first. */
  public static final float HEIGHT = 260;

  /** The least and most height a drag gives it. */
  public static final float MIN = 120;

  public static final float MAX = 1200;

  /** Closed, with no tabs. */
  public static final Terminals NONE =
      new Terminals(false, List.of(), -1, 1, HEIGHT, Optional.empty());

  public Terminals {
    tabs = List.copyOf(tabs);
    Objects.requireNonNull(grab, "grab");
    height = Math.clamp(height, MIN, MAX);
  }

  /** Tab {@code id}, if the panel has it. */
  public Optional<TermTab> tab(int id) {
    for (var t : tabs) {
      if (t.id() == id) {
        return Optional.of(t);
      }
    }
    return Optional.empty();
  }

  /** The tab shown. */
  public Optional<TermTab> shown() {
    return tab(active);
  }

  /** This panel with {@code tab} in place of the tab of its id. */
  public Terminals with(TermTab tab) {
    var out = new ArrayList<TermTab>(tabs.size());
    for (var t : tabs) {
      out.add(t.id() == tab.id() ? tab : t);
    }
    return new Terminals(open, out, active, nextId, height, grab);
  }

  public Terminals open(boolean o) {
    return new Terminals(o, tabs, active, nextId, height, grab);
  }

  public Terminals active(int id) {
    return new Terminals(open, tabs, id, nextId, height, grab);
  }

  /** The panel {@code h} tall (clamped), {@code g} the height a drag began at. */
  public Terminals height(float h, Optional<Float> g) {
    return new Terminals(open, tabs, active, nextId, h, g);
  }
}
