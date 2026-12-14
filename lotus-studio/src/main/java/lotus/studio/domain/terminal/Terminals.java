package lotus.studio.domain.terminal;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The terminals: every one running, those the panel under the editor shows, the one it shows, and
 * its height. A terminal moved to the editor area ({@code docked}) is a tab there and not in the
 * panel. Value type.
 *
 * <p>Laws ({@code TerminalRulesTest}): tab ids are distinct and below {@code nextId}; {@code
 * active} is a panel tab's id, or -1 with none; the panel is closed with no panel tab; {@code
 * docked} holds only tabs' ids; {@code height} is within {@code [MIN, MAX]}.
 *
 * @param open whether the panel is shown
 * @param tabs the terminals, in the panel's order
 * @param active the panel's shown tab's id, -1 with none
 * @param nextId the id the next tab gets
 * @param height the panel's height
 * @param grab the height when a drag of its edge began, while one goes on
 * @param docked the ids of the terminals shown in the editor area instead of the panel
 * @param drop where a terminal tab dragged over the panel's strip would land, while one is
 */
public record Terminals(
    boolean open,
    List<TermTab> tabs,
    int active,
    int nextId,
    float height,
    Optional<Float> grab,
    Set<Integer> docked,
    Optional<Drop> drop) {

  /** The panel's height at first. */
  public static final float HEIGHT = 260;

  /** The least and most height a drag gives it. */
  public static final float MIN = 120;

  public static final float MAX = 1200;

  /** Closed, with no tabs. */
  public static final Terminals NONE =
      new Terminals(false, List.of(), -1, 1, HEIGHT, Optional.empty());

  /**
   * Where a dragged terminal tab would land in the panel's strip: on tab {@code onto}'s place, or
   * after the last tab when empty. Value type.
   *
   * @param dragged the terminal dragged
   * @param onto the panel tab it would take the place of
   */
  public record Drop(int dragged, Optional<Integer> onto) {
    public Drop {
      Objects.requireNonNull(onto, "onto");
    }
  }

  /** The key of terminal {@code id}'s pill in the panel's strip, for a drag to find. */
  public record PillKey(int id) {}

  /** The key of the panel's strip, for a drag to find. */
  public record StripKey() {}

  public Terminals {
    tabs = List.copyOf(tabs);
    Objects.requireNonNull(grab, "grab");
    docked = Set.copyOf(docked);
    Objects.requireNonNull(drop, "drop");
    height = Math.clamp(height, MIN, MAX);
  }

  /** As the canonical constructor, nothing docked and nothing dragged. */
  public Terminals(
      boolean open,
      List<TermTab> tabs,
      int active,
      int nextId,
      float height,
      Optional<Float> grab) {
    this(open, tabs, active, nextId, height, grab, Set.of(), Optional.empty());
  }

  /** Tab {@code id}, wherever it is shown. */
  public Optional<TermTab> tab(int id) {
    for (var t : tabs) {
      if (t.id() == id) {
        return Optional.of(t);
      }
    }
    return Optional.empty();
  }

  /** The tabs the panel shows: those not docked, in order. */
  public List<TermTab> panel() {
    if (docked.isEmpty()) {
      return tabs;
    }
    return tabs.stream().filter(t -> !docked.contains(t.id())).toList();
  }

  /** The panel's tab shown. */
  public Optional<TermTab> shown() {
    return docked.contains(active) ? Optional.empty() : tab(active);
  }

  /** This panel with {@code tab} in place of the tab of its id. */
  public Terminals with(TermTab tab) {
    var out = new ArrayList<TermTab>(tabs.size());
    for (var t : tabs) {
      out.add(t.id() == tab.id() ? tab : t);
    }
    return new Terminals(open, out, active, nextId, height, grab, docked, drop);
  }

  public Terminals open(boolean o) {
    return new Terminals(o, tabs, active, nextId, height, grab, docked, drop);
  }

  public Terminals active(int id) {
    return new Terminals(open, tabs, id, nextId, height, grab, docked, drop);
  }

  /** The panel {@code h} tall (clamped), {@code g} the height a drag began at. */
  public Terminals height(float h, Optional<Float> g) {
    return new Terminals(open, tabs, active, nextId, h, g, docked, drop);
  }

  /** These terminals with their tabs in {@code order}, the same tabs. */
  public Terminals tabs(List<TermTab> order) {
    return new Terminals(open, order, active, nextId, height, grab, docked, drop);
  }

  /** These terminals with {@code ids} the ones docked in the editor area. */
  public Terminals docked(Set<Integer> ids) {
    return new Terminals(open, tabs, active, nextId, height, grab, ids, drop);
  }

  /** These terminals with {@code d} where a dragged tab would land in the panel's strip. */
  public Terminals drop(Optional<Drop> d) {
    return d.equals(drop)
        ? this
        : new Terminals(open, tabs, active, nextId, height, grab, docked, d);
  }
}
