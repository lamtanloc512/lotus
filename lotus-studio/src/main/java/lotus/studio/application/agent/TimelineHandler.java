package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.TimelineMessage;
import lotus.studio.domain.agent.TimelinePanel;

/**
 * The Agent view's right-hand panel's tabs and the plan's pill (ADR 0124): the Overview or the
 * Timeline shown for the session shown, the Timeline opened with the panel, the pill's button that
 * closes the panel when it shows the Timeline, and a task's steps folded. Choosing the Overview or
 * the Timeline leaves the file shown beside the chat for it, its tab staying open (ADR 0140). Asks
 * nothing.
 */
@Singleton
public final class TimelineHandler implements Handler<TimelineMessage> {

  @Override
  public Class<TimelineMessage> owns() {
    return TimelineMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, TimelineMessage msg) {
    var a = s.agent();
    var id = a.session().id();
    return Next.of(
        switch (msg) {
          case TimelineMessage.Overview o -> s.agent(TimelinePanel.overview(unshown(a), id));
          case TimelineMessage.Show v ->
              s.agent(TimelinePanel.showTimeline(unshown(a).right(true), id));
          case TimelineMessage.Toggle t ->
              a.right() && TimelinePanel.showsTimeline(a, id) && !a.preview().viewing()
                  ? s.agent(a.right(false))
                  : s.agent(TimelinePanel.showTimeline(unshown(a).right(true), id));
          case TimelineMessage.Fold(var key) -> s.agent(TimelinePanel.fold(a, id, key));
        });
  }

  private static Agent unshown(Agent a) {
    return a.previews(a.previews().with(a.session().id(), a.preview().overview()));
  }
}
