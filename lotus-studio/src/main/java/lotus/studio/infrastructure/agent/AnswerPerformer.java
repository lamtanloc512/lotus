package lotus.studio.infrastructure.agent;

import jakarta.enterprise.event.Event;
import jakarta.inject.Singleton;
import java.time.InstantSource;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.AnswerAgent;
import lotus.studio.domain.Message;
import lotus.studio.domain.agent.AgentMessage;

/**
 * Answers a paused run: the rest of the turn is reported as events, each fired into the inbox as a
 * run's are, so the transcript keeps folding in order.
 */
@Singleton
public final class AnswerPerformer implements Performer<AnswerAgent> {

  private final AgentPort port;
  private final Event<Message> events;
  private final InstantSource clock;

  public AnswerPerformer(AgentPort port, Event<Message> events, InstantSource clock) {
    this.port = port;
    this.events = events;
    this.clock = clock;
  }

  @Override
  public Class<AnswerAgent> performs() {
    return AnswerAgent.class;
  }

  @Override
  public Object perform(AnswerAgent request) {
    port.answer(
        request.root(),
        request.session(),
        request.allowed(),
        request.inputs(),
        request.mode(),
        event -> events.fire(new AgentMessage.Event(request.session(), event, clock.millis())));
    return null;
  }
}
