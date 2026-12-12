package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Dispatcher;
import lotus.studio.application.Performer;
import lotus.studio.application.Request;
import lotus.studio.application.agent.AgentHandler;
import lotus.studio.application.agent.AnswerAgent;
import lotus.studio.application.agent.BackgroundCommand;
import lotus.studio.application.agent.DeleteSession;
import lotus.studio.application.agent.ForgetMemory;
import lotus.studio.application.agent.ListSessions;
import lotus.studio.application.agent.LoadSession;
import lotus.studio.application.agent.MakeWorktree;
import lotus.studio.application.agent.ReadClock;
import lotus.studio.application.agent.ReadContext;
import lotus.studio.application.agent.RewindSession;
import lotus.studio.application.agent.RunAgent;
import lotus.studio.application.agent.SaveSession;
import lotus.studio.application.agent.SteerAgent;
import lotus.studio.application.agent.StopAgent;
import lotus.studio.application.agent.SumUp;
import lotus.studio.application.files.CopyText;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.settings.Settings;
import lotus.studio.ui.StudioView;
import lotus.studio.ui.agent.AgentView;
import org.junit.jupiter.api.Test;

/**
 * Steering in the composer, headless (ADR 0034): while the agent works Enter puts the request above
 * the composer until the agent waits on a call, then into the running turn, and ⌘↩ queues it; idle,
 * both send. A backend that will not take a steer has it queued, a turn that ends before the model
 * read a steer sends it next, and Stop gives it back to the composer.
 */
class StudioSteeringTest {

  private static final Path ROOT = Path.of("/tmp/studio-steering-test");

  /** What a steer the model has not read yet says under its bubble. */
  private static final String UNREAD = "Sending at the next step";

  /** The composer's placeholder while the agent works. */
  private static final String WORKING = "Message the agent as it works · ⌘↩ to queue";

  /** The requests run and the steers handed over, as the backend heard them. */
  private final List<String> requests = new ArrayList<>();

  private final List<String> steers = new ArrayList<>();

  /** Whether the backend takes a steer into the running turn. */
  private boolean takes = true;

  private final Dispatcher dispatcher =
      Dispatcher.of(
          List.of(new AgentHandler()),
          List.of(),
          List.of(
              performer(
                  RunAgent.class,
                  r -> {
                    requests.add(r.request());
                    return null;
                  }),
              performer(
                  SteerAgent.class,
                  r -> {
                    steers.add(r.id() + " " + r.text());
                    return takes;
                  }),
              performer(StopAgent.class, r -> null),
              performer(AnswerAgent.class, r -> null),
              performer(CopyText.class, r -> true),
              performer(ListSessions.class, r -> List.of()),
              performer(LoadSession.class, r -> null),
              performer(SaveSession.class, r -> 0L),
              performer(DeleteSession.class, r -> true),
              performer(RewindSession.class, r -> null),
              performer(ReadClock.class, r -> 0L),
              performer(BackgroundCommand.class, r -> false),
              performer(SumUp.class, r -> ""),
              performer(ForgetMemory.class, r -> true),
              performer(ReadContext.class, r -> Context.EMPTY),
              performer(MakeWorktree.class, r -> null)));

  private interface Work<R> {
    Object perform(R request);
  }

  private static <R extends Request<?>> Performer<R> performer(Class<R> type, Work<R> work) {
    return new Performer<R>() {
      @Override
      public Class<R> performs() {
        return type;
      }

      @Override
      public Object perform(R request) {
        return work.perform(request);
      }
    };
  }

  /** A studio on {@link #ROOT} whose shown session works on "Fix the build", a command running. */
  private Headless<Studio, Message> working() {
    return working(true);
  }

  /**
   * A studio on {@link #ROOT} whose shown session works on "Fix the build", a command running or
   * ({@code command} false) not.
   */
  private Headless<Studio, Message> working(boolean command) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            Optional.of(ROOT),
            Map.of(),
            Set.of(),
            Optional.empty(),
            s.folder().facts(),
            s.folder().panel());
    var a = s.agent().beside(true).ready(true);
    var asked = a.session().ask("Fix the build");
    var session =
        command
            ? Session.apply(
                asked,
                new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"mvn -q verify\"}", ""))
            : asked;
    var start = s.folder(folder).agent(a.with(session));
    var program = Program.of(start, Cmd.<Message>none(), StudioView::view, dispatcher::run);
    var app =
        Headless.start(program, Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC, true)
            .settle();
    return app.clickOn(WORKING).settle();
  }

  /**
   * A studio whose shown session's agent waits for sub-agent t1, which runs a command, nothing of
   * its own running.
   */
  private Headless<Studio, Message> delegating() {
    var app = working(false);
    emit(
        app,
        new AgentEvent.SubAgent(
            "t1",
            "Run the tests",
            "general-purpose",
            "Run mvn test",
            "",
            Session.AgentState.RUNNING,
            ""));
    emit(
        app,
        new AgentEvent.Within(
            "t1", new AgentEvent.ToolCall("c9", "execute", "{\"command\":\"mvn -q test\"}", "")));
    return app;
  }

  private static Session session(Headless<Studio, Message> app) {
    return app.state().agent().session();
  }

  private static List<String> queue(Headless<Studio, Message> app) {
    return app.state().agent().waiting().queue(session(app).id());
  }

  private static List<String> waitingToSteer(Headless<Studio, Message> app) {
    return app.state().agent().waiting().steers(session(app).id());
  }

  private static String draft(Headless<Studio, Message> app) {
    return app.state().agent().draft();
  }

  private static void emit(Headless<Studio, Message> app, AgentEvent event) {
    app.send(new AgentMessage.Event(session(app).id(), event)).settle();
  }

  @Test
  void enterWhileTheAgentWorksSendsIntoTheTurnAndTheLineGoesOnceTheModelReadsIt() {
    var app = working();
    assertThat(app.dump()).contains("text \"" + WORKING + "\"");
    app.type("Also add a test").key("enter").settle();
    var waiting = session(app).waiting();
    assertThat(waiting).extracting(Session.Steer::text).containsExactly("Also add a test");
    assertThat(steers).containsExactly(waiting.getFirst().id() + " Also add a test");
    assertThat(app.dump()).contains("text \"Also add a test\"").contains("text \"" + UNREAD + "\"");
    assertThat(queue(app)).isEmpty();
    assertThat(draft(app)).isEmpty();

    emit(app, new AgentEvent.ToolResult("c1", "BUILD SUCCESS", AgentEvent.Outcome.DONE));
    assertThat(session(app).items().getLast())
        .as("still last, still waiting")
        .isInstanceOf(Session.Steer.class);
    emit(app, new AgentEvent.Steered(waiting.getFirst().id()));
    emit(app, new AgentEvent.Text("b1", "Adding the test."));
    assertThat(app.dump()).contains("text \"Also add a test\"").doesNotContain(UNREAD);
    emit(app, new AgentEvent.Finished("", false));
    assertThat(requests).as("it went into the turn, not as a request of its own").isEmpty();
    assertThat(session(app).items())
        .extracting(i -> i.getClass().getSimpleName())
        .containsExactly("User", "Tool", "Steer", "Reply");
  }

  @Test
  void commandReturnWhileTheAgentWorksQueuesForTheTurnsEnd() {
    var app = working();
    app.type("Then update the changelog").key("mod-enter").settle();
    assertThat(steers).isEmpty();
    assertThat(queue(app)).containsExactly("Then update the changelog");
    assertThat(app.dump()).contains("text \"Next\"");
    emit(app, new AgentEvent.Finished("", false));
    assertThat(requests).containsExactly("Then update the changelog");
  }

  @Test
  void idleBothKeysSend() {
    var app = working();
    emit(app, new AgentEvent.Finished("", false));
    app.type("First").key("enter").settle();
    emit(app, new AgentEvent.Finished("", false));
    app.type("Second").key("mod-enter").settle();
    assertThat(requests).containsExactly("First", "Second");
    assertThat(steers).isEmpty();
  }

  @Test
  void aSteerTheBackendWillNotTakeWaitsInTheQueue() {
    takes = false;
    var app = working();
    app.type("Also add a test").key("enter").settle();
    assertThat(session(app).waiting()).isEmpty();
    assertThat(queue(app)).containsExactly("Also add a test");
    assertThat(app.dump()).doesNotContain(UNREAD);
    emit(app, new AgentEvent.Finished("", false));
    assertThat(requests).containsExactly("Also add a test");
  }

  @Test
  void steersAreHandedOverOneAtATimeInOrder() {
    var app = working();
    var id = session(app).id();
    var s = session(app).steer("one").steer("two");
    var state = app.state();
    var a = state.agent();
    var first = s.waiting().getFirst().id();
    var second = s.waiting().get(1).id();
    var start = state.agent(a.with(s).waiting(a.waiting().sending(id, Optional.of(first))));
    var handler = new AgentHandler();

    var next = handler.update(start, new AgentMessage.SteerAnswered(id, first, true));
    assertThat(next.state().agent().waiting().sending(id)).contains(second);

    var refused =
        handler
            .update(next.state(), new AgentMessage.SteerAnswered(id, second, false))
            .state()
            .agent();
    assertThat(refused.find(id).orElseThrow().waiting())
        .extracting(Session.Steer::text)
        .containsExactly("one");
    assertThat(refused.waiting().queue(id)).containsExactly("two");
    assertThat(refused.waiting().sending(id)).isEmpty();
  }

  @Test
  void aTurnThatEndsBeforeTheModelReadsASteerSendsItNext() {
    var app = working();
    app.type("Later").key("mod-enter").settle();
    app.type("Also add a test").key("enter").settle();
    app.type("And the docs").key("enter").settle();
    assertThat(steers).hasSize(2);
    emit(app, new AgentEvent.Finished("", false));
    assertThat(requests)
        .as("first in line, ahead of what was queued")
        .containsExactly("Also add a test");
    assertThat(queue(app)).containsExactly("And the docs", "Later");
    assertThat(session(app).items())
        .filteredOn(i -> i instanceof Session.User)
        .extracting(i -> ((Session.User) i).text())
        .containsExactly("Fix the build", "Also add a test");
    assertThat(session(app).items()).noneMatch(i -> i instanceof Session.Steer);
  }

  @Test
  void stoppingGivesUnreadSteersBackToTheComposer() {
    var app = working();
    app.type("Also add a test").key("enter").settle();
    app.type("And the docs").key("enter").settle();
    app.type("half written").settle();
    emit(app, new AgentEvent.Finished("", true));
    assertThat(draft(app)).isEqualTo("Also add a test\n\nAnd the docs\n\nhalf written");
    assertThat(queue(app)).isEmpty();
    assertThat(requests).isEmpty();
    assertThat(session(app).waiting()).isEmpty();
  }

  @Test
  void enterWhileTheAgentThinksWaitsAboveTheComposerUntilItRunsACommand() {
    var app = working(false);
    app.type("Also add a test").key("enter").settle();
    assertThat(steers).isEmpty();
    assertThat(session(app).waiting()).isEmpty();
    assertThat(waitingToSteer(app)).containsExactly("Also add a test");
    assertThat(app.dump()).contains("text \"" + AgentView.STEER_LABEL + "\"");
    assertThat(draft(app)).isEmpty();

    emit(app, new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"mvn -q verify\"}", ""));
    assertThat(session(app).waiting())
        .extracting(Session.Steer::text)
        .containsExactly("Also add a test");
    assertThat(steers).hasSize(1);
    assertThat(waitingToSteer(app)).isEmpty();
    assertThat(app.dump()).doesNotContain(AgentView.STEER_LABEL);
  }

  @Test
  void aRequestWaitingToSteerWhenTheTurnEndsIsSentNext() {
    var app = working(false);
    app.type("Later").key("mod-enter").settle();
    app.type("Also add a test").key("enter").settle();
    emit(app, new AgentEvent.Finished("", false));
    assertThat(steers).isEmpty();
    assertThat(requests).containsExactly("Also add a test");
    assertThat(queue(app)).containsExactly("Later");
  }

  @Test
  void aRequestWaitingToSteerCanBeTakenBack() {
    var app = working(false);
    app.type("Also add a test").key("enter").settle();
    app.send(new AgentMessage.Unqueue(session(app).id(), 0)).settle();
    assertThat(waitingToSteer(app)).isEmpty();
    assertThat(draft(app)).isEqualTo("Also add a test");
  }

  @Test
  void aWaitingRequestIsEditedInTheComposerBeforeWhatIsWritten() {
    var app = working();
    app.type("Then update the changelog").key("mod-enter").settle();
    app.type("half written").settle();
    app.send(new AgentMessage.EditQueued(session(app).id(), 0)).settle();
    assertThat(queue(app)).isEmpty();
    assertThat(draft(app)).isEqualTo("Then update the changelog\n\nhalf written");
  }

  @Test
  void enterWhileASubAgentWorksReachesTheAgent() {
    var app = delegating();
    app.type("Also check the docs").key("enter").settle();
    assertThat(steers).hasSize(1);
    assertThat(session(app).waiting())
        .extracting(Session.Steer::text)
        .containsExactly("Also check the docs");
    assertThat(app.dump()).doesNotContain(AgentView.STEER_LABEL);
  }

  @Test
  void theModeChipShowsTheModeOfTheSessionShown() {
    var app = working();
    var first = session(app).id();
    var mode = session(app).mode();
    var other = mode == Session.Mode.AUTO ? Session.Mode.PLAN : Session.Mode.AUTO;
    app.send(new AgentMessage.NewSession()).settle();
    var second = session(app).id();
    var loaded = Session.start(second, other).ask("Ship it");
    app.send(
            new AgentMessage.Loaded(
                Optional.of(ROOT), second, Result.ok(new SavedSession(loaded, ROOT.toString(), 0))))
        .settle();
    assertThat(app.state().agent().mode()).isEqualTo(other);
    assertThat(app.dump()).contains("text \"" + AgentView.modeName(other) + "\"");

    app.send(new AgentMessage.Select(first)).settle();
    assertThat(app.state().agent().mode()).isEqualTo(mode);
    assertThat(app.dump())
        .contains("text \"" + AgentView.modeName(mode) + "\"")
        .doesNotContain("text \"" + AgentView.modeName(other) + "\"");
  }
}
