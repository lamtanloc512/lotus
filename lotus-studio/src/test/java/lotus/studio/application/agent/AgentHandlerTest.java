package lotus.studio.application.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Carried;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.agent.QuestionCard;
import lotus.studio.domain.agent.Restored;
import lotus.studio.domain.agent.WorktreeSession;
import lotus.studio.domain.bots.Bots;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.settings.Settings;
import org.junit.jupiter.api.Test;

/**
 * What sending a request asks for: nothing with no folder open; while the session still works the
 * request waits to steer; otherwise the request is asked and the draft is taken out. And what a run
 * that could not start says.
 */
class AgentHandlerTest {

  private final AgentHandler handler = new AgentHandler();

  private static final Path ROOT = Path.of("/tmp/studio-agent-test");

  /** A studio on {@code root}, its agent ready or not, working or resting, with "do it" typed. */
  private static Studio at(boolean ready, boolean busy) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            Optional.of(ROOT),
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
          if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Ask<?> a) {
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
  void aTabClosedKeepsItsFileAndNeverAsksADelete() {
    var start = at(true, false);
    var first = start.agent().session().id();
    var studio = start.agent(start.agent().start());
    studio = studio.agent(studio.agent().library(studio.agent().library().written(first, 1_000L)));
    var next = handler.update(studio, new AgentMessage.PutAway(first));

    assertThat(next.state().agent().find(first)).isEmpty();
    assertThat(next.state().agent().library().kept()).anyMatch(f -> f.id().equals(first));
    assertThat(asked(next)).isEmpty();
  }

  @Test
  void theEditorViewsPanelShowsTheOverviewOrTheChat() {
    var next = handler.update(at(true, false), new AgentMessage.ShowBeside(true));
    assertThat(next.state().agent().panels().overview()).isTrue();
    next = handler.update(next.state(), new AgentMessage.ShowBeside(false));
    assertThat(next.state().agent().panels().overview()).isFalse();
  }

  /** A studio whose shown session was asked "earlier request" and answered, resting. */
  private static Studio answered() {
    var s = at(true, false);
    var a = s.agent();
    var session = a.session().ask("earlier request");
    session = Session.apply(session, new AgentEvent.Text("b1", "Done."));
    session = Session.apply(session, new AgentEvent.Finished("", false));
    return s.agent(a.with(session));
  }

  @Test
  void compactingAsksTheModelForASummaryOnce() {
    var next = handler.update(answered(), new AgentMessage.Compact());
    assertThat(requests(next)).singleElement().isInstanceOf(SumUp.class);
    assertThat(next.state().notice()).isEqualTo(AgentHandler.SUMMING);

    var again = handler.update(next.state(), new AgentMessage.Compact());
    assertThat(requests(again)).isEmpty();

    var nothing = handler.update(at(true, false), new AgentMessage.Compact());
    assertThat(requests(nothing)).isEmpty();
    assertThat(nothing.state().notice()).isEqualTo(AgentHandler.NOTHING_TO_SUM);
  }

  @Test
  void aSummaryMadeWhileIdleGoesInAtOnceAndTheEngineForgetsTheRest() {
    var asked = handler.update(answered(), new AgentMessage.Compact()).state();
    var id = asked.agent().session().id();
    int before = asked.agent().session().items().size();
    var next = handler.update(asked, new AgentMessage.Summed(id, Result.ok("The gist.")));

    var items = next.state().agent().session().items();
    assertThat(items).hasSize(before + 1);
    assertThat(items.getLast()).isEqualTo(new Session.Summary("The gist."));
    assertThat(next.state().agent().waiting().summing(id)).isEmpty();
    assertThat(requests(next)).anyMatch(ForgetMemory.class::isInstance);
    assertThat(requests(next)).anyMatch(SaveSession.class::isInstance);
  }

  @Test
  void aSummaryMadeWhileTheSessionWorksWaitsForTheTurnToEnd() {
    var asked = handler.update(answered(), new AgentMessage.Compact()).state();
    var id = asked.agent().session().id();
    var working = asked.agent(asked.agent().with(asked.agent().session().ask("more")));
    var made = handler.update(working, new AgentMessage.Summed(id, Result.ok("The gist.")));
    assertThat(made.state().agent().session().items()).noneMatch(Session.Summary.class::isInstance);
    assertThat(made.state().agent().waiting().summing(id)).isPresent();

    var ended =
        handler.update(
            made.state(), new AgentMessage.Event(id, new AgentEvent.Finished("", false), 5L));
    assertThat(ended.state().agent().session().items()).contains(new Session.Summary("The gist."));
    assertThat(requests(ended)).anyMatch(ForgetMemory.class::isInstance);
  }

  @Test
  void aSummaryThatFailedIsSaidAndAnotherMayBeAsked() {
    var asked = handler.update(answered(), new AgentMessage.Compact()).state();
    var id = asked.agent().session().id();
    var next = handler.update(asked, new AgentMessage.Summed(id, Result.err("no model")));
    assertThat(next.state().notice()).isEqualTo("Could not sum up the conversation: no model");
    assertThat(next.state().agent().waiting().summing(id)).isEmpty();
  }

  @Test
  void showingWhatARequestCarriesAsksTheBackendAndFillsTheDialogWhenItAnswers() {
    var start = at(true, false);
    var id = start.agent().session().id();
    var next = handler.update(start, new AgentMessage.ShowContext());
    assertThat(requests(next)).singleElement().isEqualTo(new ReadContext(ROOT, id));
    assertThat(next.state().agent().inspect().carried()).contains(Carried.reading(id));

    var tool =
        new Context.Part(Context.Kind.TOOL, "read_file", "Studio", 400, Context.Sent.EVERY, "");
    var read =
        handler.update(
            next.state(),
            new AgentMessage.ContextRead(id, Result.ok(new Context(List.of(tool), ""))));
    assertThat(read.state().agent().inspect().carried().flatMap(Carried::context))
        .hasValueSatisfying(c -> assertThat(c.parts()).containsExactly(tool));

    var shut = handler.update(read.state(), new AgentMessage.CloseContext());
    assertThat(shut.state().agent().inspect().carried()).isEmpty();
  }

  @Test
  void whatComesBackForADialogShutOrAnotherSessionIsLeftOut() {
    var start = at(true, false);
    var id = start.agent().session().id();
    var late = handler.update(start, new AgentMessage.ContextRead(id, Result.ok(Context.EMPTY)));
    assertThat(late.state().agent().inspect().carried()).isEmpty();

    var open = handler.update(start, new AgentMessage.ShowContext()).state();
    var other =
        handler.update(open, new AgentMessage.ContextRead("elsewhere", Result.ok(Context.EMPTY)));
    assertThat(other.state().agent().inspect().carried()).contains(Carried.reading(id));

    var failed = handler.update(open, new AgentMessage.ContextRead(id, Result.err("no program")));
    assertThat(failed.state().agent().inspect().carried())
        .contains(new Carried(id, Optional.empty(), "no program"));

    var none = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var nothing = handler.update(none, new AgentMessage.ShowContext());
    assertThat(requests(nothing)).isEmpty();
    assertThat(nothing.state().notice()).isEqualTo(AgentHandler.NO_FOLDER);
  }

  @Test
  void aSessionInAWorktreeNeedsARepositoryAndOpensTheWorktreeOnceMade() {
    var outside = handler.update(at(true, false), new AgentMessage.NewWorktreeSession());
    assertThat(requests(outside)).isEmpty();
    assertThat(outside.state().notice()).isEqualTo(AgentHandler.NOT_A_REPOSITORY);

    var w = new WorktreeSession(Path.of("/tmp/shop-20261212-101500"), "lotus/20261212-101500");
    var made = handler.update(at(true, false), new AgentMessage.WorktreeMade(ROOT, Result.ok(w)));
    assertThat(made.state().agent().beside()).isTrue();
    assertThat(sent(made)).contains(new FilesMessage.Open(w.folder()));
    assertThat(made.state().toasts().shown())
        .singleElement()
        .satisfies(t -> assertThat(t.tone()).isEqualTo(Kit.Tone.SUCCESS));

    var failed =
        handler.update(
            at(true, false), new AgentMessage.WorktreeMade(ROOT, Result.err("no commit")));
    assertThat(sent(failed)).isEmpty();
    assertThat(failed.state().toasts().shown())
        .singleElement()
        .satisfies(t -> assertThat(t.tone()).isEqualTo(Kit.Tone.ERROR));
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
  void whileTheSessionWorksTheRequestWaitsToSteerAndNoRunIsAsked() {
    var next = handler.update(at(true, true), new AgentMessage.Send());

    var a = next.state().agent();
    assertThat(a.waiting().steers(a.session().id())).containsExactly("do it");
    assertThat(a.draft()).isEmpty();
    assertThat(requests(next)).noneMatch(RunAgent.class::isInstance);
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
            start.agent().session(), new AgentEvent.ToolCall("q1", Questions.TOOL, input, ""));
    var paused = Session.apply(called, new AgentEvent.Approval("r1", List.of("q1")));
    var studio = start.agent(start.agent().with(paused));

    var picks = List.of(new Questions.Pick(Set.of(1), ""));
    var next = handler.update(studio, new AgentMessage.AnswerQuestion("q1", picks));

    assertThat(asked(next)).hasSize(1);
    assertThat(next.state().agent().session().asking()).isEmpty();
  }

  private static final String TWO =
      "{\"questions\":[{\"header\":\"Which\",\"question\":\"Which one?\","
          + "\"options\":[{\"label\":\"A\",\"description\":\"\"},"
          + "{\"label\":\"B\",\"description\":\"\"}],\"multiSelect\":false},"
          + "{\"header\":\"Which\",\"question\":\"Which more?\","
          + "\"options\":[{\"label\":\"C\",\"description\":\"\"},"
          + "{\"label\":\"D\",\"description\":\"\"}],\"multiSelect\":true}]}";

  private Studio asking(String input) {
    var start = at(true, true);
    var called =
        Session.apply(
            start.agent().session(), new AgentEvent.ToolCall("q1", Questions.TOOL, input, ""));
    var paused = Session.apply(called, new AgentEvent.Approval("r1", List.of("q1")));
    return start.agent(start.agent().with(paused));
  }

  @Test
  void submitWaitsUntilEveryQuestionHasAnAnswer() {
    var studio = asking(TWO);
    var one =
        handler
            .update(studio, new AgentMessage.Asking("q1", new QuestionCard.Toggle(0, 1)))
            .state();

    var next = handler.update(one, new AgentMessage.Answer(true));

    assertThat(asked(next)).isEmpty();
    assertThat(next.state().agent().session().asking()).hasSize(1);
  }

  @Test
  void submitSendsTheCardsAnswersAndClearsThem() {
    var studio = asking(TWO);
    for (var step :
        List.<QuestionCard.Step>of(
            new QuestionCard.Toggle(0, 1),
            new QuestionCard.Toggle(1, 0),
            new QuestionCard.Typed(1, "my own"))) {
      studio = handler.update(studio, new AgentMessage.Asking("q1", step)).state();
    }

    var next = handler.update(studio, new AgentMessage.Answer(true));

    assertThat(asked(next)).hasSize(1);
    var run = (AnswerAgent) requests(next).getFirst();
    assertThat(run.allowed()).containsEntry("q1", true);
    assertThat(Questions.answers(run.inputs().get("q1")))
        .containsEntry("Which one?", "B")
        .containsEntry("Which more?", "C, my own");
    assertThat(next.state().agent().cards()).isEmpty();
    assertThat(next.state().agent().session().asking()).isEmpty();
  }

  @Test
  void skipDeniesTheQuestionsWithoutAnswers() {
    var studio =
        handler
            .update(asking(TWO), new AgentMessage.Asking("q1", new QuestionCard.Toggle(0, 0)))
            .state();

    var next = handler.update(studio, new AgentMessage.Answer(false));

    var run = (AnswerAgent) requests(next).getFirst();
    assertThat(run.allowed()).containsEntry("q1", false);
    assertThat(run.inputs()).isEmpty();
    assertThat(next.state().agent().cards()).isEmpty();
  }

  @Test
  void aStepOnACallThatNoLongerAsksChangesNothing() {
    var studio = at(true, true);
    var next = handler.update(studio, new AgentMessage.Asking("gone", new QuestionCard.Move(1)));
    assertThat(next.state()).isEqualTo(studio);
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

  /** A studio whose shown session is resting after "fix it", a checkpoint of A.java and a reply. */
  private static Studio finished() {
    var s = at(true, false).agent(at(true, false).agent().typed(""));
    var shown = s.agent().session();
    var done =
        new Session(
            shown.id(),
            shown.title(),
            List.of(
                new Session.User("fix it"),
                new Session.Checkpoint("A.java", "old"),
                new Session.Reply("r", "done")),
            Session.Phase.IDLE,
            "",
            Map.of(),
            shown.mode(),
            shown.usage(),
            shown.backend());
    return s.agent(s.agent().with(done));
  }

  @Test
  void revertingAsksTheFilesBackAndChangesNothingYet() {
    var studio = finished();
    var id = studio.agent().session().id();
    var next = handler.update(studio, new AgentMessage.Revert(id, 0));

    assertThat(next.state()).isEqualTo(studio);
    assertThat(requests(next))
        .singleElement()
        .isInstanceOfSatisfying(
            RewindSession.class,
            r -> {
              assertThat(r.id()).isEqualTo(id);
              assertThat(r.files()).extracting(Session.Restore::path).containsExactly("A.java");
            });
  }

  @Test
  void revertingAnythingButAnIdleRequestAsksNothing() {
    var studio = finished();
    var id = studio.agent().session().id();
    assertThat(asked(handler.update(studio, new AgentMessage.Revert(id, 2)))).isEmpty();
    assertThat(asked(handler.update(studio, new AgentMessage.Revert("gone", 0)))).isEmpty();
    var busy = at(true, true);
    assertThat(asked(handler.update(busy, new AgentMessage.Revert(busy.agent().session().id(), 0))))
        .isEmpty();
  }

  @Test
  void onceTheFilesAreBackTheTurnGoesAndItsRequestIsTypedAgain() {
    var studio = finished();
    var id = studio.agent().session().id();
    var restored = new Restored(List.of("A.java"), List.of(), List.of());
    var next = handler.update(studio, new AgentMessage.Reverted(id, 0, Result.ok(restored)));

    assertThat(next.state().agent().session().items()).isEmpty();
    assertThat(next.state().agent().draft()).isEqualTo("fix it");
    assertThat(requests(next)).anyMatch(SaveSession.class::isInstance);
  }

  @Test
  void aFileKeptAsTheUserLeftItIsSaid() {
    var studio = finished();
    var id = studio.agent().session().id();
    var kept = new Restored(List.of(), List.of(), List.of("A.java"));
    var next = handler.update(studio, new AgentMessage.Reverted(id, 0, Result.ok(kept)));

    assertThat(next.state().notice()).contains("A.java");
    assertThat(next.state().agent().draft()).isEqualTo("fix it");
  }

  @Test
  void aRevertThatFailedKeepsTheConversation() {
    var studio = finished();
    var id = studio.agent().session().id();
    var next = handler.update(studio, new AgentMessage.Reverted(id, 0, Result.err("disk full")));

    assertThat(next.state().agent().session()).isEqualTo(studio.agent().session());
    assertThat(next.state().notice()).contains("disk full");
  }

  @Test
  void flippingAPartOpensItAndFlippingAgainClosesIt() {
    var studio = finished();
    var key = Agent.turn(studio.agent().session().id(), 0);
    var once = handler.update(studio, new AgentMessage.Flip(key)).state();

    assertThat(once.agent().open(key, true)).isFalse();
    assertThat(handler.update(once, new AgentMessage.Flip(key)).state()).isEqualTo(studio);
  }

  /** A studio whose shown session waits for {@code mvn test} to be allowed. */
  private static Studio askingToRun() {
    var start = at(true, true);
    var called =
        Session.apply(
            start.agent().session(),
            new AgentEvent.ToolCall("c1", "execute", "{\"command\": \"mvn test\"}", ""));
    var paused = Session.apply(called, new AgentEvent.Approval("r1", List.of("c1")));
    return start.agent(start.agent().with(paused));
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return asked(next).stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Send m) {
            out.accept(m.message());
          }
        })
        .toList();
  }

  @Test
  void alwaysAllowAnswersTheCallsAndKeepsARuleForEach() {
    var studio = askingToRun();
    var next = handler.update(studio, new AgentMessage.AllowAlways());
    assertThat(next.state().agent().session().asking()).isEmpty();
    assertThat(requests(next)).hasAtLeastOneElementOfType(AnswerAgent.class);
    assertThat(sent(next))
        .containsExactly(
            new lotus.studio.domain.settings.SettingsMessage.Set(
                "agent.allowed_commands", "mvn test"));
  }

  @Test
  void alwaysAllowWithNothingWaitingAsksNothing() {
    assertThat(asked(handler.update(at(true, true), new AgentMessage.AllowAlways()))).isEmpty();
  }

  @Test
  void aCommandGoesToTheBackgroundOnlyWhileTheSessionWorks() {
    var resting = handler.update(at(true, false), new AgentMessage.Background());
    assertThat(asked(resting)).isEmpty();
    assertThat(resting.state().notice()).contains(AgentHandler.NO_COMMAND);
    var working = at(true, true);
    assertThat(requests(handler.update(working, new AgentMessage.Background())))
        .containsExactly(new BackgroundCommand(working.agent().session().id()));
    var none =
        handler.update(
            working,
            new AgentMessage.Backgrounded(working.agent().session().id(), Result.ok(false)));
    assertThat(none.state().notice()).contains(AgentHandler.NO_COMMAND);
  }

  @Test
  void aSessionABotRunsIsToldItsTaskAndRunsOnItsBotInItsWorktree() {
    var s = at(true, false);
    s = s.agent(s.agent().opened(Session.Mode.PLAN, "Review"));
    var bot =
        new Bots.Bot(
            "reviewer",
            "Reviewer",
            "",
            "",
            AgentSettings.Provider.CODEX,
            "",
            "gpt-5",
            AgentSettings.Effort.HIGH,
            Session.Mode.PLAN,
            true);
    var tree = ROOT.resolveSibling("studio-agent-test-tree");
    var state =
        s.crew().state().bots(List.of(bot)).spawned("s2", new Bots.Spawned("s1", "reviewer"));
    s = s.crew(s.crew().state(state).tree("s2", tree));

    var next = handler.update(s, new AgentMessage.Tell("s2", "Look at Main."));
    var run =
        requests(next).stream()
            .filter(RunAgent.class::isInstance)
            .map(RunAgent.class::cast)
            .findFirst()
            .orElseThrow();
    assertThat(run.root()).isEqualTo(tree);
    assertThat(run.mode()).isEqualTo(Session.Mode.PLAN);
    assertThat(run.on())
        .contains(new Model(AgentSettings.Provider.CODEX, "gpt-5", "", AgentSettings.Effort.HIGH));
    assertThat(next.state().agent().session().id()).isEqualTo("s1");
    assertThat(next.state().agent().find("s2").orElseThrow().busy()).isTrue();

    var busy = handler.update(next.state(), new AgentMessage.Tell("s2", "Also the tests."));
    assertThat(requests(busy)).noneMatch(RunAgent.class::isInstance);
    assertThat(handler.update(s, new AgentMessage.Tell("s9", "x")).state()).isEqualTo(s);
  }
}
