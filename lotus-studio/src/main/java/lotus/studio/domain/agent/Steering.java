package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;

/**
 * Steering (ADR 0034): when a request written while the agent works can go into its running turn,
 * and where the ones it never read go when the turn ends. Pure functions.
 *
 * <p>Laws ({@code SteerEndLawsTest}): a turn that finished or failed puts its unread steers, then
 * those still waiting to steer, first in the queue, ahead of what was queued, and leaves the draft
 * as it was; a turn the user stopped in the shown session gives them back to the composer, before
 * what is written there, and leaves the queue as it was. Nothing is lost and the order is kept.
 */
public final class Steering {

  private Steering() {}

  /** Whether {@code s}'s agent waits on a tool call it made. */
  public static boolean runsCommand(Session s) {
    for (var item : s.items()) {
      if (item instanceof Session.Tool t && t.state() == Session.ToolState.RUNNING) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether {@code s}'s agent waits on a call: a command, or a sub-agent working in the foreground.
   * Then a request waiting to steer can go into its turn, read when the call is done.
   */
  public static boolean waitsOnCall(Session s) {
    return runsCommand(s) || !foreground(s).isEmpty();
  }

  /**
   * The calls of {@code s}'s sub-agents that work in the foreground, the agent waiting for their
   * answers.
   */
  public static List<String> foreground(Session s) {
    var out = new ArrayList<String>();
    for (var item : s.items()) {
      if (item instanceof Session.SubAgent a && a.state() == Session.AgentState.RUNNING) {
        out.add(a.id());
      }
    }
    return List.copyOf(out);
  }

  /**
   * {@code a} once session {@code s}'s turn ended with {@code end}: the steers the model never read
   * leave the transcript and, with those never handed over, wait first in the queue, or, when the
   * user stopped the turn of the shown session, go back into the composer before what is written
   * there.
   */
  public static Agent ended(Agent a, Session s, AgentEvent.Finished end) {
    return ended(a, s, end, 0);
  }

  /**
   * {@link #ended(Agent, Session, AgentEvent.Finished)} with the end received at {@code at}
   * (milliseconds since 1970; {@code 0}: not read), which stamps the turn's end.
   */
  public static Agent ended(Agent a, Session s, AgentEvent.Finished end, long at) {
    var id = s.id();
    var over = Session.end(s, end, at);
    var unread = new ArrayList<>(over.requests());
    unread.addAll(a.waiting().steers(id));
    var waiting = a.waiting().sending(id, Optional.empty()).steers(id, List.of());
    var next = a.with(over.session());
    if (end.stopped() && a.session().id().equals(id) && !unread.isEmpty()) {
      return next.waiting(waiting).typed(id, given(unread, a.draft(id)));
    }
    return next.waiting(waiting.queued(id, unread, true));
  }

  /**
   * The composer's text with {@code requests} given back before {@code draft}, a blank line between
   * each.
   */
  public static String given(List<String> requests, String draft) {
    var parts = new ArrayList<>(requests);
    if (!draft.isBlank()) {
      parts.add(draft);
    }
    return String.join("\n\n", parts);
  }
}
