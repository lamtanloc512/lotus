package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.api.Next;
import lotus.api.Result;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.files.CopyText;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;

/**
 * The sessions with the agent: a new one, selecting one, typing in one, closing one, the mode the
 * next request runs with, sending that request, stopping the run and folding what the agent reports
 * back into the transcript. What runs is another feature's: this asks {@link RunAgent} and {@link
 * StopAgent}.
 */
@Singleton
public final class AgentHandler implements Handler<AgentMessage> {

  /** What is said when a request is sent with no model chosen. */
  public static final String NO_MODEL = "Choose a model in Settings to start.";

  /** What is said when a request is sent with no folder open. */
  public static final String NO_FOLDER = "Open a folder first: the agent works in one.";

  @Override
  public Class<AgentMessage> owns() {
    return AgentMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(RunAgent.class, StopAgent.class, AnswerAgent.class, CopyText.class);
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
      case AgentMessage.Stop() -> stop(s);
      case AgentMessage.Allow(var allowed) -> allow(s, allowed);
      case AgentMessage.AnswerQuestion(var call, var picks) -> answerQuestion(s, call, picks);
      case AgentMessage.CopyCode(var code) ->
          Next.of(s, Requests.ask(new CopyText(code), AgentMessage.Copied::new));
      case AgentMessage.Copied(var outcome) ->
          Next.of(outcome.fold(copied -> s, error -> s.notice(error)));
      case AgentMessage.Readiness(var ready) -> Next.of(s.agent(a.ready(ready)));
      case AgentMessage.Started(var id, var outcome) -> started(s, id, outcome);
      case AgentMessage.Event(var id, var event) ->
          Next.of(
              a.find(id).map(session -> s.agent(a.with(Session.apply(session, event)))).orElse(s));
    };
  }

  /**
   * The request typed in the session shown sent: it is added to the transcript and the engine is
   * asked to run it. Nothing is sent with no folder open or while the session still works; the
   * draft is only taken out when the request is. A model that is not ready yet is the engine's to
   * report, so the request is always tried and its answer is what the user reads.
   */
  private static Next<Studio, Message> send(Studio s) {
    var a = s.agent();
    var text = a.draft().strip();
    if (text.isEmpty()) {
      return Next.of(s);
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    var session = a.session();
    if (session.busy()) {
      return Next.of(s.notice("The agent is still working; stop it before sending again."));
    }
    var sent = session.ask(text);
    return Next.of(
        s.agent(a.typed("").with(sent)),
        Requests.ask(
            new RunAgent(root.get(), session.id(), text, a.mode()),
            r -> new AgentMessage.Started(session.id(), r)));
  }

  /**
   * The session shown stopped: the engine is asked to stop it and reports that it ended, which is
   * the event that puts it back to resting. Nothing is asked while it rests.
   */
  private static Next<Studio, Message> stop(Studio s) {
    var session = s.agent().session();
    if (!session.busy()) {
      return Next.of(s);
    }
    return Next.of(
        s,
        Requests.ask(new StopAgent(session.id()), r -> new AgentMessage.Started(session.id(), r)));
  }

  /**
   * Every call the session shown waits for allowed or denied at once, and the turn going on. With
   * no call waiting nothing is asked.
   */
  private static Next<Studio, Message> allow(Studio s, boolean allowed) {
    var a = s.agent();
    var session = a.session();
    var asking = session.asking();
    if (asking.isEmpty()) {
      return Next.of(s);
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    var answers = new LinkedHashMap<String, Boolean>();
    for (var call : asking) {
      answers.put(call.call(), allowed);
    }
    var going = session.answered();
    return Next.of(
        s.agent(a.with(going)),
        Requests.ask(
            new AnswerAgent(root.get(), session.id(), answers, a.mode()),
            r -> new AgentMessage.Started(session.id(), r)));
  }

  /**
   * The agent's question answered: the call runs with the input the answers make ({@link
   * Questions#answered}), the transcript is told what it now runs with, and the turn goes on.
   */
  private static Next<Studio, Message> answerQuestion(
      Studio s, String call, List<Questions.Pick> picks) {
    var a = s.agent();
    var session = a.session();
    Optional<Session.Tool> asked =
        session.asking().stream().filter(t -> t.call().equals(call)).findFirst();
    if (asked.isEmpty()) {
      return Next.of(s);
    }
    var root = s.folder().root();
    if (root.isEmpty()) {
      return Next.of(s.notice(NO_FOLDER));
    }
    var tool = asked.get();
    var answered =
        Questions.parse(tool.input()).map(q -> q.answered(tool.input(), picks)).orElse("");
    if (answered.isEmpty()) {
      return Next.of(s);
    }
    var going =
        Session.apply(
            session.answered(), new AgentEvent.ToolCall(call, Questions.TOOL, answered, ""));
    return Next.of(
        s.agent(a.with(going)),
        Requests.ask(
            new AnswerAgent(
                root.get(), session.id(), Map.of(call, true), Map.of(call, answered), a.mode()),
            r -> new AgentMessage.Started(session.id(), r)));
  }

  /** A run that could not start is said, and its session put back to resting. */
  private static Next<Studio, Message> started(Studio s, String id, Result<Void> outcome) {
    var a = s.agent();
    return outcome.fold(
        ok -> Next.of(s),
        error ->
            Next.of(
                s.notice(error)
                    .agent(a.find(id).map(session -> a.with(session.interrupted())).orElse(a))));
  }
}
