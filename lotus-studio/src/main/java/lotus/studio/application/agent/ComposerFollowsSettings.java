package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Model;

/**
 * The composer's model and its readiness follow the settings: when the AI settings name a model
 * other than the one the sessions show, or another provider or address, the composer shows the new
 * one, and whether it can run is asked again instead of keeping the answer the window started with.
 *
 * <p>Laws: after any message the sessions' model is the settings'; a message that changes neither
 * the model nor its readiness leaves the answer as it was.
 */
@Singleton
public final class ComposerFollowsSettings implements Reaction {

  @Override
  public int priority() {
    return 415;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var set = Model.of(s.settings());
    var a = s.agent();
    if (set.model().equals(a.model())
        && set.effort() == a.effort()
        && set.equals(Model.of(before.settings()))) {
      return next;
    }
    return Next.of(
        s,
        next.cmd()
            .combine(Requests.send(new AgentMessage.ModelPicked(set.model(), set.effort())))
            .combine(
                Requests.ask(
                    new ModelReady(),
                    r -> new AgentMessage.Readiness(r.fold(x -> x, e -> false)))));
  }
}
