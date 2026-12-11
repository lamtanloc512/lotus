package lotus.studio.domain.agent;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What the Agent view's Trajectory and Statistics tabs keep between frames (ADR 0124): each tab's
 * own state, and the item a Trajectory row last asked the conversation to show. Scroll is the
 * runtime's, kept per session by the lists' keys. Value type.
 *
 * @param trajectory the Trajectory tab's chips, search and the row a strip mark asked for
 * @param statistics the Statistics tab's unfolded turns
 * @param opened the item a row was pressed on, for the conversation to show ({@link
 *     HeaderMessage.Open}); empty once none was, or the conversation took it
 * @param carried what a request carries, while that dialog is open ({@link Carried})
 */
public record Inspect(
    Trail trajectory, Figures statistics, Optional<Opened> opened, Optional<Carried> carried) {

  /** Nothing chosen: every row shown, no search, every turn folded. */
  public static final Inspect EMPTY =
      new Inspect(Trail.EMPTY, Figures.EMPTY, Optional.empty(), Optional.empty());

  public Inspect {
    Objects.requireNonNull(trajectory, "trajectory");
    Objects.requireNonNull(statistics, "statistics");
    Objects.requireNonNull(opened, "opened");
    Objects.requireNonNull(carried, "carried");
  }

  /** With the dialog of what a request carries open as {@code c}, or (empty) shut. */
  public Inspect carried(Optional<Carried> c) {
    return new Inspect(trajectory, statistics, opened, c);
  }

  /**
   * An item of a session for the conversation to show.
   *
   * @param session the session's id
   * @param item the index of the item in its items
   */
  public record Opened(String session, int item) {
    public Opened {
      Objects.requireNonNull(session, "session");
    }
  }

  /**
   * The Trajectory tab's state.
   *
   * @param shown the kinds of rows the chips leave on
   * @param query the search
   * @param reveal the row a strip mark asked to show, until it was scrolled to ({@link
   *     HeaderMessage.Revealed})
   * @param token counts the marks pressed, so pressing the same one again scrolls to it again
   */
  public record Trail(
      Set<Trajectory.Kind> shown, String query, Optional<String> reveal, int token) {

    public static final Trail EMPTY =
        new Trail(EnumSet.allOf(Trajectory.Kind.class), "", Optional.empty(), 0);

    public Trail {
      shown = shown.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(shown));
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(reveal, "reveal");
    }

    /** Which rows the chips and the search leave. */
    public Trajectory.Filter filter() {
      return new Trajectory.Filter(shown, query);
    }
  }

  /**
   * The Statistics tab's state.
   *
   * @param flipped the turns turned from how the session shows them, by {@link #key}
   * @param all the sessions whose turns all show their steps ("Expand all")
   */
  public record Figures(Set<String> flipped, Set<String> all) {

    public static final Figures EMPTY = new Figures(Set.of(), Set.of());

    public Figures {
      flipped = Set.copyOf(flipped);
      all = Set.copyOf(all);
    }

    /** Whether turn {@code turn} of session {@code session} shows its steps. */
    public boolean open(String session, String turn) {
      return all.contains(session) != flipped.contains(key(session, turn));
    }

    /** The key a turn's fold is kept under. */
    public static String key(String session, String turn) {
      return session + ":" + turn;
    }
  }

  public Inspect trajectory(Trail s) {
    return new Inspect(s, statistics, opened, carried);
  }

  public Inspect statistics(Figures s) {
    return new Inspect(trajectory, s, opened, carried);
  }

  public Inspect opened(Optional<Opened> o) {
    return new Inspect(trajectory, statistics, o, carried);
  }
}
