package lotus.studio.infrastructure.agent;

import jakarta.enterprise.event.Event;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.RunAgent;
import lotus.studio.domain.Message;
import lotus.studio.domain.agent.AgentMessage;

/**
 * Runs one request: the agent reports each event as it comes, and each is fired into the inbox as
 * an {@link AgentMessage.Event}, so the loop folds it into the session's transcript in order while
 * the command keeps running. The answer says nothing: the events carry everything.
 */
@Singleton
public final class RunPerformer implements Performer<RunAgent> {

  private final AgentPort port;
  private final Event<Message> events;

  public RunPerformer(AgentPort port, Event<Message> events) {
    this.port = port;
    this.events = events;
  }

  @Override
  public Class<RunAgent> performs() {
    return RunAgent.class;
  }

  @Override
  public Object perform(RunAgent request) {
    events.fire(new AgentMessage.Readiness(port.ready()));
    port.run(
        request.root(),
        request.session(),
        request.request(),
        request.mode(),
        event -> events.fire(new AgentMessage.Event(request.session().id(), event)));
    return null;
  }
}
