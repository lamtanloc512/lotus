package lotus.studio.infrastructure.agent;

import jakarta.enterprise.event.Event;
import jakarta.inject.Singleton;
import java.time.InstantSource;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.RunAgent;
import lotus.studio.domain.Message;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.lsp.TrustMessage;

/**
 * Runs one request: the agent reports each event as it comes, and each is fired into the inbox as
 * an {@link AgentMessage.Event}, so the loop folds it into the session's transcript in order while
 * the command keeps running, stamped with the time it came (ADR 0125); the request is stamped when
 * the run begins. The answer says nothing: the events carry everything.
 */
@Singleton
public final class RunPerformer implements Performer<RunAgent> {

  private final AgentPort port;
  private final Event<Message> events;
  private final InstantSource clock;

  public RunPerformer(AgentPort port, Event<Message> events, InstantSource clock) {
    this.port = port;
    this.events = events;
    this.clock = clock;
  }

  @Override
  public Class<RunAgent> performs() {
    return RunAgent.class;
  }

  @Override
  public Object perform(RunAgent request) {
    events.fire(new AgentMessage.Readiness(port.ready()));
    events.fire(new AgentMessage.Sent(request.session().id(), clock.millis()));
    var asked = port.untrusted(request.root());
    if (!asked.isEmpty()) {
      events.fire(new TrustMessage.Ask(asked));
    }
    port.run(
        request.root(),
        request.session(),
        request.request(),
        request.mode(),
        request.on(),
        event ->
            events.fire(new AgentMessage.Event(request.session().id(), event, clock.millis())));
    return null;
  }
}
