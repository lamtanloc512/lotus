package lotus.studio.application.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.settings.Settings;
import org.junit.jupiter.api.Test;

/**
 * What sending a request asks for: nothing while no model is ready, nothing with no folder open,
 * nothing while the session still works; otherwise the request is asked and the draft is taken out.
 * And what a run that could not start says.
 */
class AgentHandlerTest {

  private final AgentHandler handler = new AgentHandler();

  /** A studio on {@code root}, its agent ready or not, working or resting, with "do it" typed. */
  private static Studio at(boolean ready, boolean busy) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            Optional.of(Path.of("/tmp/studio-agent-test")),
            Map.of(),
            Set.of(),
            Optional.empty(),
            s.folder().facts(),
            s.folder().panel());
    var a = s.agent().ready(ready).typed("do it");
    if (busy) {
      a = a.with(a.session().ask("earlier request"));
    }
    return s.folder(folder).agent(a);
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    return switch (next.cmd()) {
      case Cmd.None<Message> n -> List.of();
      case Cmd.Leaf<Message> leaf -> List.of(leaf);
      case Cmd.Batch<Message>(var leaves) -> List.copyOf(leaves);
    };
  }

  /** What the commands ask for, in order. */
  private static List<Object> requests(Next<Studio, Message> next) {
    return asked(next).stream()
        .mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, ?> p
              && p.work() instanceof lotus.studio.application.Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  @Test
  void aModelThatIsNotReadyIsTheEnginesToReportSoTheRequestIsStillAsked() {
    var next = handler.update(at(false, false), new AgentMessage.Send());

    assertThat(requests(next)).anyMatch(RunAgent.class::isInstance);
    assertThat(requests(next)).anyMatch(SaveSession.class::isInstance);
    assertThat(next.state().agent().draft()).isEmpty();
    assertThat(next.state().agent().session().busy()).isTrue();
  }

  @Test
  void readinessComesInAsAMessageSoItCanFollowASettingsChange() {
    var studio = at(false, false);
    var next = handler.update(studio, new AgentMessage.Readiness(true));

    assertThat(next.state().agent().ready()).isTrue();
  }

  @Test
  void nothingIsAskedWithNoFolderOpen() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var next =
        handler.update(s.agent(s.agent().ready(true).typed("do it")), new AgentMessage.Send());

    assertThat(next.state().notice()).isEqualTo(AgentHandler.NO_FOLDER);
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void nothingIsAskedWhileTheSessionStillWorks() {
    var next = handler.update(at(true, true), new AgentMessage.Send());

    assertThat(next.state().notice()).contains("still working");
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void sendingAddsTheRequestClearsTheDraftAndAsksTheRun() {
    var next = handler.update(at(true, false), new AgentMessage.Send());

    assertThat(next.state().agent().draft()).isEmpty();
    assertThat(next.state().agent().session().busy()).isTrue();
    assertThat(next.state().agent().session().items()).contains(new Session.User("do it"));
    assertThat(requests(next)).anyMatch(RunAgent.class::isInstance);
    assertThat(requests(next)).anyMatch(SaveSession.class::isInstance);
  }

  @Test
  void stoppingAsksTheStopOnlyWhileItWorks() {
    assertThat(asked(handler.update(at(true, false), new AgentMessage.Stop()))).isEmpty();
    assertThat(asked(handler.update(at(true, true), new AgentMessage.Stop()))).hasSize(1);
  }

  @Test
  void anEventFoldsIntoItsOwnSessionOnly() {
    var start = at(true, true);
    var studio = start.agent(start.agent().start());
    var second = studio.agent().session().id();
    var next =
        handler.update(studio, new AgentMessage.Event(second, new AgentEvent.Text("b1", "hello")));

    assertThat(next.state().agent().find(second).orElseThrow().items())
        .anyMatch(i -> i instanceof Session.Reply);
    assertThat(next.state().agent().sessions().getFirst().items())
        .noneMatch(i -> i instanceof Session.Reply);
  }

  @Test
  void allowingAnswersEveryCallTheRunWaitsFor() {
    var start = at(true, true);
    var session = start.agent().session();
    var called =
        Session.apply(session, new AgentEvent.ToolCall("c1", "read_file", "{}", "Pad.java"));
    var paused = Session.apply(called, new AgentEvent.Approval("r1", List.of("c1")));
    var studio = start.agent(start.agent().with(paused));
    assertThat(studio.agent().session().asking()).hasSize(1);

    var next = handler.update(studio, new AgentMessage.Allow(true));

    assertThat(asked(next)).hasSize(1);
    assertThat(next.state().agent().session().asking()).isEmpty();
  }

  @Test
  void answeringAQuestionRunsTheCallWithTheAnswersAndTellsTheTranscript() {
    var input =
        "{\"questions\":[{\"header\":\"Which\",\"question\":\"Which one?\","
            + "\"options\":[{\"label\":\"A\",\"description\":\"\"},"
            + "{\"label\":\"B\",\"description\":\"\"}],\"multi\":false}]}";
    var start = at(true, true);
    var called =
        Session.apply(
            start.agent().session(),
            new AgentEvent.ToolCall("q1", lotus.agent.Questions.TOOL, input, ""));
    var paused = Session.apply(called, new AgentEvent.Approval("r1", List.of("q1")));
    var studio = start.agent(start.agent().with(paused));

    var picks = List.of(new lotus.agent.Questions.Pick(java.util.Set.of(1), ""));
    var next = handler.update(studio, new AgentMessage.AnswerQuestion("q1", picks));

    assertThat(asked(next)).hasSize(1);
    assertThat(next.state().agent().session().asking()).isEmpty();
  }

  @Test
  void allowingWithNothingWaitingAsksNothing() {
    assertThat(asked(handler.update(at(true, true), new AgentMessage.Allow(true)))).isEmpty();
  }

  @Test
  void aRunThatCouldNotStartSaysSoAndPutsTheSessionBackToResting() {
    var studio = at(true, true);
    var next =
        handler.update(
            studio, new AgentMessage.Started(studio.agent().session().id(), Result.err("no key")));

    assertThat(next.state().notice()).isEqualTo("no key");
    assertThat(next.state().agent().session().busy()).isFalse();
  }
}
