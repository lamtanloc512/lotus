package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.agent.Session;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;

/**
 * The sessions with the agent: a new one, selecting one, typing in one, closing one, and the mode
 * and model the next request runs with. Every answer is a pure change of {@link
 * lotus.studio.domain.agent.Agent}; what runs a request is another handler's.
 */
@Singleton
public final class AgentHandler implements Handler<AgentMessage> {

  @Override
  public Class<AgentMessage> owns() {
    return AgentMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, AgentMessage msg) {
    var a = s.agent();
    return switch (msg) {
      case AgentMessage.NewSession() -> Next.of(s.agent(a.start()));
      case AgentMessage.Select(var id) -> Next.of(s.agent(a.select(id)));
      case AgentMessage.Draft(var text) -> Next.of(s.agent(a.typed(text)));
      case AgentMessage.Close(var id) -> Next.of(s.agent(a.close(id)));
      case AgentMessage.ModePicked(var mode) -> Next.of(s.agent(a.mode(mode)));
      case AgentMessage.ModelPicked(var model, var effort) ->
          Next.of(s.agent(a.model(model, effort)));
      case AgentMessage.Show(var beside) -> Next.of(s.agent(a.beside(beside)));
      case AgentMessage.Send() -> send(s);
      case AgentMessage.Stop() -> Next.of(s.agent(a.with(a.session().interrupted())));
      case AgentMessage.Event(var id, var event) ->
          Next.of(
              a.find(id).map(session -> s.agent(a.with(Session.apply(session, event)))).orElse(s));
    };
  }

  /**
   * The request typed in the session shown sent: as a new request while the session rests, as a
   * steering line while it works. An empty request changes nothing, and the draft is always taken
   * out of the composer.
   */
  private static Next<Studio, Message> send(Studio s) {
    var a = s.agent();
    var text = a.draft().strip();
    if (text.isEmpty()) {
      return Next.of(s);
    }
    var session = a.session();
    var sent = session.busy() ? session.steer(text) : session.ask(text);
    return Next.of(s.agent(a.typed("").with(sent)));
  }
}
