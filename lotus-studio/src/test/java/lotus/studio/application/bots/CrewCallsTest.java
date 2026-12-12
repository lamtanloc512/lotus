package lotus.studio.application.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.studio.application.Requests;
import lotus.studio.application.agent.MakeWorktree;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.agent.WorktreeSession;
import lotus.studio.domain.bots.Bots;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.bots.CrewCall;
import lotus.studio.domain.bots.CrewRules;
import lotus.studio.domain.files.Folder;
import lotus.studio.domain.settings.Settings;
import org.junit.jupiter.api.Test;

/**
 * The crew's calls as the window answers them (ADR 0076): a session started with a bot opens in a
 * tab of its own beside the one shown and is given the bot's task, a session a bot runs starts
 * none, a session hears only about the sessions it started, and a proposed bot waits in the dialog
 * until the user answers it. Every call is answered once.
 */
class CrewCallsTest {

  private final BotsHandler handler = new BotsHandler();

  private static final Path ROOT = Path.of("/tmp/studio-crew-test");

  private static final Bots.Bot REVIEWER =
      new Bots.Bot(
          "reviewer",
          "Reviewer",
          "Reads a diff and points out mistakes",
          "Be brief.",
          AgentSettings.Provider.CLAUDE_CODE,
          "",
          "opus",
          AgentSettings.Effort.HIGH,
          Session.Mode.PLAN,
          false);

  /** A studio on {@link #ROOT} whose bots are read: the reviewer, and {@code more}. */
  private Studio start(Bots.Bot... more) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var folder =
        new Folder(
            Optional.of(ROOT),
            Map.of(),
            Set.of(),
            Optional.empty(),
            s.folder().facts(),
            s.folder().panel());
    var bots = new ArrayList<Bots.Bot>();
    bots.add(REVIEWER);
    bots.addAll(List.of(more));
    return handler.update(s.folder(folder), new BotsMessage.Read(Result.ok(bots))).state();
  }

  private static List<Cmd.Leaf<Message>> leaves(Next<Studio, Message> next) {
    return switch (next.cmd()) {
      case Cmd.None<Message> n -> List.of();
      case Cmd.Leaf<Message> leaf -> List.of(leaf);
      case Cmd.Batch<Message>(var all) -> List.copyOf(all);
    };
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    var out = new ArrayList<Object>();
    for (var leaf : leaves(next)) {
      if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Ask<?> ask) {
        out.add(ask.request());
      }
    }
    return out;
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    var out = new ArrayList<Message>();
    for (var leaf : leaves(next)) {
      if (leaf instanceof Cmd.Perform<?, ?> p && p.work() instanceof Requests.Send send) {
        out.add(send.message());
      }
    }
    return out;
  }

  /** The answers {@code next} gives, by call. */
  private static List<AnswerCrew> answers(Next<Studio, Message> next) {
    return asked(next).stream()
        .filter(AnswerCrew.class::isInstance)
        .map(AnswerCrew.class::cast)
        .toList();
  }

  private Next<Studio, Message> ask(Studio s, long id, String session, CrewCall call) {
    return handler.update(s, new BotsMessage.Asked(id, session, call));
  }

  @Test
  void aSessionStartedWithABotOpensBesideTheShownOneAndIsGivenTheBotsTask() {
    var next = ask(start(), 1, "s1", new CrewCall.Spawn("reviewer", "Review", "Look at Main."));
    var a = next.state().agent();

    assertThat(a.sessions()).extracting(Session::id).containsExactly("s1", "s2");
    assertThat(a.session().id()).isEqualTo("s1");
    var child = a.find("s2").orElseThrow();
    assertThat(child.title()).isEqualTo("Review");
    assertThat(child.mode()).isEqualTo(Session.Mode.PLAN);
    assertThat(next.state().crew().state().spawned())
        .containsEntry("s2", new Bots.Spawned("s1", "reviewer"));
    assertThat(next.state().crew().runsOn("s2"))
        .contains(
            new Model(AgentSettings.Provider.CLAUDE_CODE, "opus", "", AgentSettings.Effort.HIGH));
    assertThat(sent(next))
        .contains(
            new SidebarMessage.Spawned("s2", "s1"),
            new AgentMessage.Tell("s2", CrewRules.task(REVIEWER, "Look at Main.")));
    assertThat(answers(next)).containsExactly(new AnswerCrew(1, CrewRules.started("s2", REVIEWER)));
  }

  @Test
  void aSessionABotRunsStartsNoneOfItsOwn() {
    var s = ask(start(), 1, "s1", new CrewCall.Spawn("reviewer", "", "Look.")).state();
    var again = ask(s, 2, "s2", new CrewCall.Spawn("reviewer", "", "Look again."));

    assertThat(again.state().agent().sessions()).hasSize(2);
    assertThat(answers(again)).containsExactly(new AnswerCrew(2, CrewRules.SPAWNED_DO_NOT_SPAWN));
    assertThat(answers(ask(s, 3, "s2", new CrewCall.ListBots())))
        .containsExactly(new AnswerCrew(3, CrewRules.SPAWNED_DO_NOT_SPAWN));
  }

  @Test
  void aBotTheSessionTurnedOffOrNoPromptStartsNothing() {
    var s = start();
    s = handler.update(s, new BotsMessage.Toggle("s1", "reviewer")).state();
    var off = ask(s, 1, "s1", new CrewCall.Spawn("reviewer", "", "Look."));
    assertThat(off.state().agent().sessions()).hasSize(1);
    assertThat(answers(off).getFirst().text()).startsWith("No bot reviewer for this session.");
    var blank = ask(start(), 2, "s1", new CrewCall.Spawn("reviewer", "", "  "));
    assertThat(blank.state().agent().sessions()).hasSize(1);
    assertThat(answers(blank)).hasSize(1);
  }

  @Test
  void aSessionHearsOnlyAboutTheSessionsItStartedAndTellsOnlyThose() {
    var s = ask(start(), 1, "s1", new CrewCall.Spawn("reviewer", "Review", "Look.")).state();
    s = s.agent(s.agent().start());

    var mine = ask(s, 2, "s1", new CrewCall.Status("s2"));
    assertThat(answers(mine).getFirst().text()).startsWith("Session s2 \"Review\", bot reviewer:");
    var other = ask(s, 3, "s3", new CrewCall.Status("s2"));
    assertThat(answers(other).getFirst().text()).startsWith("s2 is not a session you started.");

    var told = ask(s, 4, "s1", new CrewCall.Tell("s2", "Also the tests."));
    assertThat(sent(told)).containsExactly(new AgentMessage.Tell("s2", "Also the tests."));
    assertThat(answers(told)).containsExactly(new AnswerCrew(4, "Sent to s2 as its next request."));
    var refused = ask(s, 5, "s3", new CrewCall.Tell("s2", "Stop."));
    assertThat(sent(refused)).isEmpty();
    assertThat(answers(refused)).hasSize(1);
  }

  @Test
  void aCallFromNoSessionOfThisWindowIsToldSo() {
    var next = ask(start(), 7, "s9", new CrewCall.ListBots());
    assertThat(answers(next)).containsExactly(new AnswerCrew(7, CrewRules.noSession("s9")));
  }

  @Test
  void aProposedBotWaitsInTheDialogAndTheAgentHearsWhatTheUserSaved() {
    var s = start();
    var proposed = ask(s, 1, "s1", new CrewCall.SaveBot(Map.of("name", "Tester", "mode", "auto")));
    assertThat(answers(proposed)).isEmpty();
    var d = proposed.state().crew().editing().orElseThrow();
    assertThat(d.isNew()).isTrue();
    assertThat(d.bot().mode()).isEqualTo(Session.Mode.AUTO);
    assertThat(d.proposal()).isPresent();

    var busy = ask(proposed.state(), 2, "s1", new CrewCall.SaveBot(Map.of("name", "Other")));
    assertThat(answers(busy)).containsExactly(new AnswerCrew(2, CrewRules.BUSY));

    var saved = handler.update(proposed.state(), new BotsMessage.Save());
    var kept = saved.state().crew().state().bot("tester").orElseThrow();
    assertThat(kept.origin()).isEqualTo(s.agent().session().title());
    assertThat(saved.state().crew().editing()).isEmpty();
    assertThat(answers(saved)).containsExactly(new AnswerCrew(1, CrewRules.saved(kept, true)));
  }

  @Test
  void aProposalShutOrADeletionKeptOrDoneIsToldToTheAgent() {
    var s = start();
    var proposed = ask(s, 1, "s1", new CrewCall.SaveBot(Map.of("name", "Tester"))).state();
    var shut = handler.update(proposed, new BotsMessage.Discard());
    assertThat(answers(shut)).containsExactly(new AnswerCrew(1, "The user did not save the bot."));

    var deleting = ask(s, 2, "s1", new CrewCall.DeleteBot("reviewer")).state();
    assertThat(handler.update(deleting, new BotsMessage.Save()).state()).isEqualTo(deleting);
    var kept = handler.update(deleting, new BotsMessage.Discard());
    assertThat(kept.state().crew().state().bot("reviewer")).isPresent();
    assertThat(answers(kept)).containsExactly(new AnswerCrew(2, "The user kept bot reviewer."));
    var gone = handler.update(deleting, new BotsMessage.Delete("reviewer"));
    assertThat(gone.state().crew().state().bot("reviewer")).isEmpty();
    assertThat(answers(gone)).containsExactly(new AnswerCrew(2, "The user deleted bot reviewer."));

    var unknown = ask(s, 3, "s1", new CrewCall.DeleteBot("nobody"));
    assertThat(unknown.state().crew().editing()).isEmpty();
    assertThat(answers(unknown).getFirst().text()).startsWith("No bot nobody.");
  }

  @Test
  void aWorktreeBotsSessionWaitsForItsWorktreeThenWorksThere() {
    var s = start();
    var tree =
        new Bots.Bot(
            "tree",
            "Tree",
            "",
            "",
            AgentSettings.Provider.CLAUDE_CODE,
            "",
            "",
            AgentSettings.Effort.MEDIUM,
            Session.Mode.ACCEPT_EDITS,
            true);
    s = s.crew(s.crew().state(s.crew().state().put(tree)));

    var none = ask(s, 1, "s1", new CrewCall.Spawn("tree", "", "Fix it."));
    assertThat(asked(none)).noneMatch(MakeWorktree.class::isInstance);
    assertThat(answers(none).getFirst().text()).contains("has no worktree");

    var w = new WorktreeSession(ROOT.resolveSibling("studio-crew-test-tree"), "lotus/fix");
    var made =
        handler.update(none.state(), new BotsMessage.TreeMade(2, "s2", "Fix it.", Result.ok(w)));
    assertThat(made.state().crew().root("s2", ROOT)).isEqualTo(w.folder());
    assertThat(made.state().crew().root("s1", ROOT)).isEqualTo(ROOT);
    assertThat(sent(made)).containsExactly(new AgentMessage.Tell("s2", "Fix it."));
    assertThat(answers(made).getFirst().text()).contains("It works in " + w.folder());

    var failed =
        handler.update(
            none.state(), new BotsMessage.TreeMade(3, "s2", "Fix it.", Result.err("no commit")));
    assertThat(sent(failed)).isEmpty();
    assertThat(answers(failed))
        .containsExactly(new AnswerCrew(3, "Session s2 has no worktree: no commit"));
  }

  @Test
  void theWorkspaceBringsBackTheSessionsBotsRunAndTheirWorktrees() {
    var tree = ROOT.resolveSibling("t");
    var back =
        handler.update(
            start(),
            new BotsMessage.Spawns(
                Map.of("s2", new Bots.Spawned("s1", "reviewer")), Map.of("s2", tree)));
    assertThat(back.state().crew().runsOn("s2")).isPresent();
    assertThat(back.state().crew().root("s2", ROOT)).isEqualTo(tree);
    assertThat(sent(back)).containsExactly(new SidebarMessage.Spawned("s2", "s1"));
  }
}
