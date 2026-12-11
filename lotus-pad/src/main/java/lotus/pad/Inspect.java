package lotus.pad;

import java.util.Objects;
import java.util.Optional;

/**
 * What the Agent view's Trajectory and Statistics tabs keep between frames (ADR 0124): each tab's
 * own state, and the item a Trajectory row last asked the conversation to show. Scroll is the
 * runtime's, kept per session by the lists' keys. Value type.
 *
 * @param trajectory the Trajectory tab's chips, search and the row a strip mark asked for
 * @param statistics the Statistics tab's unfolded turns
 * @param opened the item a row was pressed on, for the conversation to show ({@link
 *     TrajectoryView.Open}); empty once none was, or the conversation took it
 */
record Inspect(
    TrajectoryView.State trajectory, StatisticsView.State statistics, Optional<Opened> opened) {

  /** Nothing chosen: every row shown, no search, every turn folded. */
  static final Inspect EMPTY =
      new Inspect(TrajectoryView.State.EMPTY, StatisticsView.State.EMPTY, Optional.empty());

  Inspect {
    Objects.requireNonNull(trajectory, "trajectory");
    Objects.requireNonNull(statistics, "statistics");
    Objects.requireNonNull(opened, "opened");
  }

  /**
   * An item of a session for the conversation to show.
   *
   * @param session the session's id
   * @param item the index of the item in its items
   */
  record Opened(String session, int item) {
    Opened {
      Objects.requireNonNull(session, "session");
    }
  }

  /** What {@code m} keeps for the tabs. */
  static Inspect of(Pad.Model m) {
    return m.harness().layout().chat().inspect();
  }

  /** {@code m} keeping {@code i} for the tabs. */
  static Pad.Model with(Pad.Model m, Inspect i) {
    var h = m.harness();
    var chat = h.layout().chat();
    var next = chat.inspect(i);
    return next == chat ? m : m.harness(h.layout(h.layout().chat(next)));
  }

  Inspect trajectory(TrajectoryView.State s) {
    return new Inspect(s, statistics, opened);
  }

  Inspect statistics(StatisticsView.State s) {
    return new Inspect(trajectory, s, opened);
  }

  Inspect opened(Optional<Opened> o) {
    return new Inspect(trajectory, statistics, o);
  }
}
