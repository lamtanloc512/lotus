package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.List;

/**
 * What the Agent view's right-hand panel shows of one session (ADR 0124): its Overview or its
 * Timeline, and which of the Timeline's tasks are folded. Both are view state turned from the way
 * the panel shows by default, so they are kept as {@link Agent#flipped} keys of their own, per
 * session, and never in a session. Pure functions.
 *
 * <p>Laws ({@code TimelineLawsTest}): folding a task twice gives the folds back; choosing the
 * Timeline or the Overview keeps the folds; the panel's keys differ from each other and from the
 * conversation's.
 */
public final class TimelinePanel {

  private TimelinePanel() {}

  /** The key that, flipped, shows session {@code session}'s Timeline rather than its Overview. */
  public static String timeline(String session) {
    return session + ":timeline";
  }

  /** The key that, flipped, folds the steps of task {@code task} in session {@code session}. */
  public static String task(String session, String task) {
    return session + ":task:" + task;
  }

  /** Whether the panel shows session {@code session}'s Timeline. */
  public static boolean showsTimeline(Agent a, String session) {
    return a.flipped().contains(timeline(session));
  }

  /** Session {@code session}'s Timeline shown. */
  public static Agent showTimeline(Agent a, String session) {
    return showsTimeline(a, session) ? a : a.flip(timeline(session));
  }

  /** Session {@code session}'s Overview shown. */
  public static Agent overview(Agent a, String session) {
    return showsTimeline(a, session) ? a.flip(timeline(session)) : a;
  }

  /** Task {@code task} of session {@code session}'s Timeline folded, or opened if it was folded. */
  public static Agent fold(Agent a, String session, String task) {
    return a.flip(task(session, task));
  }

  /** The keys of session {@code session}'s folded tasks, in no set order. */
  public static List<String> folded(Agent a, String session) {
    var prefix = task(session, "");
    var out = new ArrayList<String>();
    for (var key : a.flipped()) {
      if (key.startsWith(prefix)) {
        out.add(key.substring(prefix.length()));
      }
    }
    out.sort(null);
    return List.copyOf(out);
  }
}
