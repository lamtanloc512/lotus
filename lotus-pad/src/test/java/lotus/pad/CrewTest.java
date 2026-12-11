package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.Bots;
import lotus.pad.agent.CrewDesk;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * An agent starts sessions with the user's bots: each in a tab of its own, the agent's session
 * staying shown, on the bot's model, effort and mode with its instructions; it reads where they are
 * and tells them more; a session turns bots off or gives one another model for itself; the bots are
 * edited in their dialog and kept.
 */
class CrewTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("crew");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  static final Bots.Bot REVIEWER =
      new Bots.Bot(
          "reviewer",
          "Reviewer",
          "Reads a diff and points out mistakes",
          "Be terse.\nName the file and line.",
          AgentSettings.Provider.CLAUDE_CODE,
          "",
          "claude-sonnet-4-6",
          AgentSettings.Effort.HIGH,
          Session.Mode.AUTO,
          false);

  /** A backend that never ends a turn by itself, with the user's bots and what it was asked. */
  static class Crewed extends SteeringTest.Steerable {
    final List<Bots.Bot> kept = new ArrayList<>();
    final List<String> sessions = new ArrayList<>();
    final List<Path> folders = new ArrayList<>();
    List<Bots.Bot> bots = List.of(REVIEWER);

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      sessions.add(session + " " + mode);
      folders.add(folder);
      super.run(folder, session, request, mode, emit);
      emit.accept(new AgentEvent.Text("b" + sessions.size(), "Line 12 of A.java is wrong."));
      emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public List<Bots.Bot> bots() {
      return bots;
    }

    @Override
    public void keepBots(List<Bots.Bot> list) {
      kept.clear();
      kept.addAll(list);
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad(Crewed agent) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, agent);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1300, 820),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private static String ask(
      Headless<Pad.Model, Pad.Msg> app,
      Function<CompletableFuture<String>, CrewDesk.Request> request) {
    var answer = new CompletableFuture<String>();
    app.send(new Crews.Asked(request.apply(answer))).settle();
    assertThat(answer).as("answered").isDone();
    return answer.join();
  }

  @Example
  void anAgentStartsASessionWithABotAndTalksToIt() {
    var agent = new Crewed();
    var app = pad(agent);
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();

    assertThat(ask(app, f -> new CrewDesk.ListBots(main, f)))
        .contains("reviewer (Reviewer): Reads a diff")
        .contains("claude code claude-sonnet-4-6, high effort, does everything without asking");
    var answer =
        ask(
            app,
            f -> new CrewDesk.Spawn(main, "reviewer", "Review the diff", "Review HEAD~1..HEAD", f));
    var h = app.state().harness();
    var child = h.layout().tabs().getLast();
    assertThat(answer).startsWith("Started session " + child + " with bot reviewer");
    assertThat(child).isNotEqualTo(main);
    assertThat(h.session().id()).as("the agent's own session stays shown").isEqualTo(main);
    assertThat(h.byId(child).orElseThrow().title()).isEqualTo("Review the diff");
    assertThat(agent.requests.getLast())
        .isEqualTo(
            "Instructions for this session:\n"
                + "Be terse.\n"
                + "Name the file and line.\n\n"
                + "Task:\n"
                + "Review HEAD~1..HEAD");
    assertThat(agent.sessions.getLast()).isEqualTo(child + " AUTO");
    var pick = h.layout().pick(child).orElseThrow();
    assertThat(pick.provider()).isEqualTo(AgentSettings.Provider.CLAUDE_CODE);
    assertThat(pick.model()).isEqualTo("claude-sonnet-4-6");
    assertThat(pick.effort()).isEqualTo(AgentSettings.Effort.HIGH);

    assertThat(ask(app, f -> new CrewDesk.Status(main, "", f)))
        .contains(
            "- " + child + " \"Review the diff\"" + " (reviewer): done, idle. Last reply: Line 12");
    assertThat(ask(app, f -> new CrewDesk.Status(main, child, f)))
        .contains("done, idle")
        .contains("Last reply:\nLine 12 of A.java is wrong.");

    assertThat(ask(app, f -> new CrewDesk.Message(main, child, "Check the tests too", f)))
        .contains("as its next request");
    assertThat(agent.requests.getLast()).isEqualTo("Check the tests too");
    assertThat(ask(app, f -> new CrewDesk.Spawn(child, "reviewer", "", "More", f)))
        .isEqualTo(Crews.SPAWNED_DO_NOT_SPAWN);
    assertThat(ask(app, f -> new CrewDesk.Status(main, "s99", f)))
        .contains("not a session you started");
    assertThat(ask(app, f -> new CrewDesk.Spawn(main, "writer", "", "Write", f)))
        .contains("No bot writer")
        .contains("There are: reviewer");
  }

  /**
   * A bot that works in a worktree: once the worktree is made, the session works there, and showing
   * its tab moves the window to that worktree; showing the agent's own tab moves it back.
   */
  @Example
  void aSessionInAWorktreeWorksThereAndItsTabShowsThatWorktree() throws IOException {
    var agent = new Crewed();
    var inTree =
        new Bots.Bot(
            "reviewer",
            "Reviewer",
            "Reads a diff",
            "Be terse.",
            AgentSettings.Provider.CLAUDE_CODE,
            "",
            "claude-sonnet-4-6",
            AgentSettings.Effort.HIGH,
            Session.Mode.AUTO,
            true);
    agent.bots = List.of(inTree);
    var app = pad(agent);
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    var request =
        new CrewDesk.Spawn(
            main, "reviewer", "Review", "Review the diff", new CompletableFuture<>());
    app.send(new Crews.Asked(request)).settle();
    var child = app.state().harness().layout().tabs().getLast();
    var tree = Files.createDirectories(root.resolve("trees").resolve(child));
    app.send(new Crews.TreeMade(request, child, "reviewer", Result.ok(tree))).settle();

    assertThat(app.state().harness().layout().root(child, root)).isEqualTo(tree);
    assertThat(agent.folders.getLast()).as("the bot works in its worktree").isEqualTo(tree);

    var h = app.state().harness();
    app.send(new Harness.PickSession(h.sessions().indexOf(h.byId(child).orElseThrow()))).settle();
    assertThat(app.state().root()).isEqualTo(tree.toAbsolutePath().normalize());
    h = app.state().harness();
    app.send(new Harness.PickSession(h.sessions().indexOf(h.byId(main).orElseThrow()))).settle();
    assertThat(app.state().root()).isEqualTo(root.toAbsolutePath().normalize());
  }

  /**
   * In a real repository whose project row is folded, a bot's worktree made by git joins the
   * project, and showing the bot's tab opens the row so the worktree's row is the one shown as
   * current.
   */
  @Example
  void showingABotsTabOpensItsProjectAtItsWorktree() throws Exception {
    var base = root;
    root = Files.createDirectories(base.resolve("repo")).toRealPath();
    try {
      botsTabOpensItsWorktree();
    } finally {
      root = base;
    }
  }

  private void botsTabOpensItsWorktree() throws Exception {
    git(root, "init", "-q");
    Files.writeString(root.resolve("A.java"), "class A {}\n");
    git(root, "add", ".");
    git(root, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "start");
    var agent = new Crewed();
    agent.bots =
        List.of(
            new Bots.Bot(
                "reviewer",
                "Reviewer",
                "Reads a diff",
                "Be terse.",
                AgentSettings.Provider.CLAUDE_CODE,
                "",
                "claude-sonnet-4-6",
                AgentSettings.Effort.HIGH,
                Session.Mode.AUTO,
                true));
    var app = pad(agent);
    app.type("Ship the feature").key("enter").settle();
    var main = app.state().harness().session().id();
    app.send(
            new Crews.Asked(
                new CrewDesk.Spawn(
                    main, "reviewer", "Review", "Review the diff", new CompletableFuture<>())))
        .settle();
    var child = app.state().harness().layout().tabs().getLast();
    for (int i = 0; i < 200 && app.state().harness().layout().root(child, root).equals(root); i++) {
      Thread.sleep(20);
      app.settle();
    }
    var tree = app.state().harness().layout().root(child, root);
    assertThat(tree).as("git made the bot's worktree").isNotEqualTo(root);
    assertThat(app.state().projects().expanded()).doesNotContain(root);

    var h = app.state().harness();
    app.send(new Harness.PickSession(h.sessions().indexOf(h.byId(child).orElseThrow()))).settle();
    for (int i = 0; i < 200 && app.state().projects().owner(tree).isEmpty(); i++) {
      Thread.sleep(20);
      app.settle();
    }

    assertThat(app.state().root()).isEqualTo(tree);
    assertThat(app.state().projects().roots()).containsExactly(root);
    assertThat(app.state().projects().owner(tree)).contains(root);
    assertThat(app.state().projects().expanded()).contains(root);
  }

  private static void git(Path folder, String... args) throws Exception {
    var command = new ArrayList<String>(List.of("git", "-C", folder.toString()));
    command.addAll(List.of(args));
    var process = new ProcessBuilder(command).redirectErrorStream(true).start();
    var out = new String(process.getInputStream().readAllBytes());
    assertThat(process.waitFor()).as(out).isZero();
  }

  /**
   * A session turns a bot off, or gives it another model for itself; the agent then sees the bot as
   * the session has it.
   */
  @Example
  void aSessionTurnsABotOffOrGivesItAnotherModel() {
    var agent = new Crewed();
    var app = pad(agent);
    var main = app.state().harness().session().id();
    app.send(
            new Crews.Override(
                main, "reviewer", Bots.Override.NONE.model(Optional.of("claude-opus-4-5"))))
        .settle();
    assertThat(ask(app, f -> new CrewDesk.ListBots(main, f))).contains("claude-opus-4-5");
    ask(app, f -> new CrewDesk.Spawn(main, "reviewer", "", "Look", f));
    var child = app.state().harness().layout().tabs().getLast();
    assertThat(app.state().harness().layout().pick(child).orElseThrow().model())
        .isEqualTo("claude-opus-4-5");

    app.send(new Crews.Toggle(main, "reviewer")).settle();
    assertThat(ask(app, f -> new CrewDesk.ListBots(main, f)))
        .contains("No bots are on for this session");
    assertThat(ask(app, f -> new CrewDesk.Spawn(main, "reviewer", "", "Look", f)))
        .contains("No bot reviewer");
  }

  /** The bots' panel makes one in its dialog; Save keeps the list, Delete takes it out. */
  @Example
  void theDialogMakesKeepsAndDeletesABot() {
    var agent = new Crewed();
    agent.bots = List.of();
    var app = pad(agent);
    app.send(new Crews.NewBot()).settle();
    var editing = (Crews.Editing) app.state().harness().dialog().orElseThrow();
    app.send(
            new Crews.Edit(
                editing
                    .bot()
                    .named("Test Writer")
                    .role("Writes the missing tests")
                    .effort(AgentSettings.Effort.LOW)
                    .mode(Session.Mode.ASK)
                    .worktree(true)))
        .settle();
    app.send(new Crews.SaveBot()).settle();
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(agent.kept)
        .singleElement()
        .satisfies(b -> {
          assertThat(b.id()).isEqualTo("test-writer");
          assertThat(b.role()).isEqualTo("Writes the missing tests");
          assertThat(b.effort()).isEqualTo(AgentSettings.Effort.LOW);
          assertThat(b.worktree()).isTrue();
        });
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    app.press("Bots").settle(); // the sidebar's Bots place lists them
    assertThat(app.dump()).contains("text \"Test Writer\"");
    app.key("escape").settle();
    app.send(new Crews.DeleteBot("test-writer")).settle();
    assertThat(agent.kept).isEmpty();
  }

  private static CompletableFuture<String> propose(
      Headless<Pad.Model, Pad.Msg> app,
      Function<CompletableFuture<String>, CrewDesk.Request> request) {
    var answer = new CompletableFuture<String>();
    app.send(new Crews.Asked(request.apply(answer))).settle();
    return answer;
  }

  /**
   * An agent proposes a bot: the dialog opens filled in and says who proposed it, nothing is kept
   * until the user saves; the agent is told what the user did, the bot keeps where it came from;
   * Discard tells it nothing was kept.
   */
  @Example
  void anAgentProposesABotAndTheUserSavesIt() {
    var agent = new Crewed();
    agent.bots = List.of();
    var app = pad(agent);
    app.type("Set up a team").key("enter").settle();
    var main = app.state().harness().session().id();
    assertThat(ask(app, f -> new CrewDesk.ListBots(main, f)))
        .contains("Propose one with save_bot")
        .contains("Providers a bot can run on")
        .contains("Modes: ask, edits, plan, auto");

    var answer =
        propose(
            app,
            f ->
                new CrewDesk.SaveBot(
                    main,
                    Map.of(
                        "name",
                        "Log Reader",
                        "role",
                        "Reads logs and finds the first error",
                        "provider",
                        "Anthropic",
                        "model",
                        "claude-haiku-4-5",
                        "effort",
                        "low",
                        "mode",
                        "plan",
                        "instructions",
                        "Quote the line."),
                    f));
    assertThat(answer).as("waits for the user").isNotDone();
    var editing = (Crews.Editing) app.state().harness().dialog().orElseThrow();
    assertThat(editing.proposal()).isPresent();
    assertThat(editing.bot().mode()).isEqualTo(Session.Mode.PLAN);
    assertThat(app.dump()).contains("proposes this bot");
    assertThat(agent.kept).isEmpty();
    app.send(new Crews.Edit(editing.bot().effort(AgentSettings.Effort.MEDIUM)))
        .settle(); // the user changes it
    app.send(new Crews.SaveBot()).settle();
    assertThat(answer.join())
        .startsWith("The user saved bot log-reader:")
        .contains("medium effort")
        .contains("plans only");
    assertThat(agent.kept)
        .singleElement()
        .satisfies(b -> {
          assertThat(b.model()).isEqualTo("claude-haiku-4-5");
          assertThat(b.instructions()).isEqualTo("Quote the line.");
          assertThat(b.origin()).isEqualTo(app.state().harness().session().title());
        });

    var dropped =
        propose(
            app,
            f ->
                new CrewDesk.SaveBot(
                    main, Map.of("name", "Spare", "role", "x", "provider", "Anthropic"), f));
    app.send(new Harness.CloseDialog()).settle();
    assertThat(dropped.join()).isEqualTo("The user did not save the bot.");
    assertThat(agent.kept).hasSize(1);

    assertThat(
            ask(
                app,
                f -> new CrewDesk.SaveBot(main, Map.of("name", "X", "provider", "Nowhere"), f)))
        .startsWith("No provider Nowhere");
    assertThat(ask(app, f -> new CrewDesk.SaveBot(main, Map.of("name", "X", "effort", "huge"), f)))
        .startsWith("No effort huge");

    var delete = propose(app, f -> new CrewDesk.DeleteBot(main, "log-reader", f));
    assertThat(app.dump()).contains("proposes to delete this bot");
    app.send(new Crews.DeleteBot("log-reader")).settle();
    assertThat(delete.join()).isEqualTo("The user deleted bot log-reader.");
    assertThat(agent.kept).isEmpty();
  }

  /**
   * Law, by example: a session's bots and who started it read back from the workspace as written.
   */
  @Example
  void theWorkspaceKeepsASessionsBotsAndWhoStartedIt() {
    var tabs =
        List.of(
            new Workspace.SessionTab(
                Optional.of("a"),
                Optional.empty(),
                Map.of(
                    "reviewer",
                    new Bots.Override(true, Optional.empty(), Optional.empty()),
                    "writer",
                    new Bots.Override(
                        false, Optional.of("gpt 6"), Optional.of(AgentSettings.Effort.LOW))),
                Optional.empty()),
            new Workspace.SessionTab(
                Optional.of("b"),
                Optional.empty(),
                Map.of(),
                Optional.of(new Workspace.By(0, "reviewer"))));
    var w =
        new Workspace(
            true,
            true,
            Workspace.Page.FILES,
            false,
            tabs,
            0,
            List.of(),
            -1,
            Optional.empty(),
            false,
            List.of(),
            -1,
            Workspace.GitLook.DEFAULT);
    assertThat(Workspace.decode(Workspace.encode(w))).isEqualTo(Result.ok(w));
  }
}
