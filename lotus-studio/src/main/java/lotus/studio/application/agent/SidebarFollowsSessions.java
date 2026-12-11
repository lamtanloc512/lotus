package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.SessionSidebar;

/**
 * The Agent view's sidebar follows the sessions (ADR 0124): a session whose run ended while another
 * was shown is marked as having a reply not seen, the shown one is seen, and a session closed is
 * forgotten ({@link SessionSidebar#observed}).
 *
 * <p>Law: a message that changes neither the sessions nor the one shown leaves the answer as it
 * was.
 */
@Singleton
public final class SidebarFollowsSessions implements Reaction {

  @Override
  public int priority() {
    return 425;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var after = next.state();
    if (after.agent() == before.agent()) {
      return next;
    }
    var p = after.pickers();
    var side = p.sidebar().observed(before.agent(), after.agent());
    return side == p.sidebar() ? next : Next.of(after.pickers(p.sidebar(side)), next.cmd());
  }
}
