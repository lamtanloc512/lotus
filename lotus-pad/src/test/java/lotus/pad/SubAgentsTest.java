package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionFiles;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Sub-agents in the conversation: a card with a row each and its live state, a dialog that follows
 * one as it works, the panel's list, the status line, and a session with sub-agents kept on disk.
 */
class SubAgentsTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("subagents");
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private static AgentEvent in(String agent, AgentEvent e) {
    return new AgentEvent.Within(agent, e);
  }

  /**
   * A model that starts two sub-agents: Ada, who asks before she cleans, and Bo, who runs the
   * tests; once the user allows Ada's command, both finish and the agent answers.
   */
  static class Port implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    final List<Map<String, Boolean>> answers = new ArrayList<>();

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      emit.accept(
          new AgentEvent.SubAgent(
              "a1",
              "Ada",
              "worker",
              "Write HealthCheckExample.java\nwith a main method",
              "gpt-6.2-sol",
              Session.AgentState.RUNNING,
              ""));
      emit.accept(
          new AgentEvent.SubAgent(
              "a2",
              "Bo",
              "explorer",
              "Find the tests that cover the health check",
              "",
              Session.AgentState.RUNNING,
              ""));
      emit.accept(in("a2", new AgentEvent.Thinking("t1", "Where are the tests?")));
      emit.accept(
          in("a2", new AgentEvent.ToolCall("c2", "execute", "{\"command\":\"mvn test\"}", "")));
      emit.accept(in("a1", new AgentEvent.Usage(12_400, 0, 1_200, 0)));
      emit.accept(
          in("a1", new AgentEvent.ToolCall("c3", "execute", "{\"command\":\"make clean\"}", "")));
      emit.accept(new AgentEvent.Approval(session, List.of("c3")));
    }

    @Override
    public void answer(
        Path folder,
        String session,
        Map<String, Boolean> allowed,
        Session.Mode mode,
        Consumer<AgentEvent> emit) {
      answers.add(allowed);
      emit.accept(in("a1", new AgentEvent.ToolResult("c3", "cleaned", AgentEvent.Outcome.DONE)));
      emit.accept(
          in(
              "a1",
              new AgentEvent.FileChanged(
                  "HealthCheckExample.java", "", "class HealthCheckExample {}\n")));
      emit.accept(in("a1", new AgentEvent.Text("r1", "Wrote HealthCheckExample.java.")));
      emit.accept(AgentEvent.SubAgent.state("a1", Session.AgentState.DONE));
      emit.accept(
          in("a2", new AgentEvent.ToolResult("c2", "BUILD SUCCESS", AgentEvent.Outcome.DONE)));
      emit.accept(in("a2", new AgentEvent.Finished("", false)));
      emit.accept(new AgentEvent.Text("m1", "Both helpers are done."));
      emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public void stop(String session) {}

    @Override
    public boolean ready() {
      return true;
    }

    @Override
    public String model() {
      return "gpt-a";
    }

    @Override
    public AgentSettings settings() {
      return new AgentSettings(
          AgentSettings.Provider.OPENAI, "k", "gpt-a", "https://api.example.com/v1");
    }

    @Override
    public void configure(AgentSettings s, AgentOptions o) {}

    @Override
    public String saveKey(String key) {
      return "gpt-a";
    }
  }

  private Headless<Pad.Model, Pad.Msg> started(Port port) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            port,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of);
    var app =
        Headless.start(
                Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 900),
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.type("Make a health check example").key("enter").settle();
    return app;
  }

  @Example
  void aCardListsTheSubAgentsWithWhatEachDoesNow() {
    var app = started(new Port());
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Subagents\"")
        .contains("text \"Ada\"")
        .contains("text \"worker\"")
        .contains("text \"Bo\"")
        .contains("text \"2 running\"")
        .contains("text \"Write HealthCheckExample.java\"")
        .contains("text \"Running mvn test\"")
        .contains("text \"Waiting for your OK\"");
    assertThat(dump).contains(" spin");
    var s = app.state().harness().session();
    assertThat(s.items())
        .noneMatch(i -> i instanceof Session.Tool); // their commands are theirs, not the agent's
    assertThat(s.asking()).extracting(Session.Tool::call).containsExactly("c3");
    assertThat(dump)
        .contains("make clean")
        .contains("text \"Ada (subagent) wants to:\""); // asked under the conversation
  }

  /**
   * Lotuspad's own agent: Ada asks the user about her command inside her own conversation, and Bo
   * waits for the main agent's answer to his question.
   */
  static class Asking extends Port {
    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      emit.accept(
          new AgentEvent.SubAgent(
              "task-1", "Ada", "Ada", "Clean up", "m", Session.AgentState.RUNNING, ""));
      emit.accept(
          new AgentEvent.SubAgent(
              "task-2", "Bo", "Bo", "Find it", "m", Session.AgentState.RUNNING, ""));
      emit.accept(
          in(
              "task-2",
              new AgentEvent.ToolCall("q1", "ask_parent", "{\"question\":\"Which module?\"}", "")));
      emit.accept(AgentEvent.SubAgent.state("task-2", Session.AgentState.WAITING));
      emit.accept(
          in(
              "task-1",
              new AgentEvent.ToolCall("c3", "execute", "{\"command\":\"make clean\"}", "")));
      emit.accept(in("task-1", new AgentEvent.Approval("r", List.of("c3"))));
    }
  }

  @Example
  void aSubagentsApprovalCardNamesItAndOneWaitingForTheAgentSaysSo() {
    var port = new Asking();
    var app = started(port);
    var dump = app.dump();
    assertThat(dump).contains("text \"Ada (subagent) wants to:\"").contains("make clean");
    assertThat(dump)
        .contains("text \"Asks the main agent\"")
        .contains("text \"Asks the main agent: Which module?\"")
        .contains("text \"1 running · 1 asking\"");
    var s = app.state().harness().session();
    assertThat(s.phase()).isEqualTo(Session.Phase.ASKING);
    assertThat(s.agent("task-2").orElseThrow().state()).isEqualTo(Session.AgentState.WAITING);
    app.press("Allow").settle();
    assertThat(port.answers).containsExactly(Map.of("c3", true));
  }

  @Example
  void aRowOpensItsSubAgentWhichFollowsItsWorkAndEscapeCloses() {
    var app = started(new Port());
    app.press("Bo").settle();
    assertThat(app.state().harness().dialog()).contains(new Harness.AgentView("s1", "a2"));
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Find the tests that cover the health check\"")
        .contains("text \"Task\"")
        .contains("text \"Running mvn test…\"")
        .contains("text \"Thinking\"");
    var inner = app.state().harness().session().agent("a2").orElseThrow().session().id();
    app.send(new Harness.Flip(Chat.steps(inner, "c2")))
        .send(new Harness.Flip(Chat.card(inner, "c2")))
        .settle();
    assertThat(app.dump()).contains("Copy[text=mvn test]");
    app.send(
            new Harness.Event(
                "s1",
                in(
                    "a2",
                    new AgentEvent.ToolResult("c2", "BUILD SUCCESS", AgentEvent.Outcome.DONE))))
        .settle();
    app.send(new Harness.Event("s1", in("a2", new AgentEvent.Text("r2", "The tests pass."))))
        .settle();
    assertThat(app.dump()).contains("text \"The tests pass.\"");
    app.key("escape").settle();
    assertThat(app.state().harness().dialog()).isEmpty();
  }

  @Example
  void theAnswerReachesTheSubAgentsCallAndEveryoneFinishes() {
    var port = new Port();
    var app = started(port);
    app.press("Allow").settle();
    assertThat(port.answers).containsExactly(Map.of("c3", true));
    var s = app.state().harness().session();
    assertThat(s.busy()).isFalse();
    assertThat(s.agents())
        .extracting(Session.SubAgent::state)
        .containsExactly(Session.AgentState.DONE, Session.AgentState.DONE);
    assertThat(s.changes()).containsKey("HealthCheckExample.java");
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"2 done\"")
        .contains("text \"Wrote HealthCheckExample.java.\"")
        .doesNotContain(" spin");
  }

  @Example
  void thePanelListsThemAndOpensOne() {
    var app = started(new Port());
    app.send(new Harness.ShowRight()).settle();
    assertThat(app.dump()).contains("text \"Subagents\"");
    var rows = app.dump().lines().filter(l -> l.contains("text \"Ada\"")).count();
    assertThat(rows).isEqualTo(2); // the card and the panel
    app.send(new Harness.OpenAgent("s1", "a1")).settle();
    assertThat(app.dump())
        .contains("text \"Write HealthCheckExample.java\"")
        .contains("$ make clean");
  }

  /**
   * The panel's row and the dialog's header say the model a sub-agent runs on and what its own
   * calls used.
   */
  @Example
  void theModelAndUsageOfASubAgentShow() {
    var app = started(new Port());
    app.send(new Harness.ShowRight()).settle();
    var model = HarnessView.modelName("gpt-6.2-sol");
    assertThat(app.dump()).contains("text \"" + model + " · 12.4K context · 1.2K out\"");
    assertThat(app.state().harness().session().usage().output())
        .isZero(); // the session's own is untouched
    app.send(new Harness.OpenAgent("s1", "a1")).settle();
    assertThat(app.dump())
        .contains("text \"" + model + "\"")
        .contains("text \"12.4K context · 1.2K out\"");
  }

  @Example
  void theWorkingLineSaysItWaitsForItsSubAgents() {
    var s = Session.start("s", Session.Mode.ASK).ask("go");
    s = Session.apply(s, AgentEvent.SubAgent.state("a", Session.AgentState.RUNNING));
    s = Session.apply(s, AgentEvent.SubAgent.state("b", Session.AgentState.RUNNING));
    assertThat(HarnessView.doing(s)).isEqualTo("Waiting for 2 subagents");
    s = Session.apply(s, AgentEvent.SubAgent.state("a", Session.AgentState.DONE));
    assertThat(HarnessView.doing(s)).isEqualTo("Waiting for 1 subagent");
    s = Session.apply(s, new AgentEvent.Thinking("t", "Now what?"));
    assertThat(HarnessView.doing(s)).isEqualTo("Thinking");
  }

  @Example
  void eachSecondTheSessionWorksCountsForItsSubAgentsAtWork() {
    var app = started(new Port());
    for (int i = 0; i < 3; i++) {
      app.advance(Duration.ofSeconds(1)).settle();
    }
    var h = app.state().harness();
    int elapsed = h.layout().elapsed("s1").orElseThrow();
    assertThat(elapsed).isEqualTo(3);
    assertThat(h.session().agent("a2").orElseThrow().seconds()).isEqualTo(elapsed);
    assertThat(app.dump()).contains("text \"3s\"");
  }

  @Example
  void aSessionWithSubAgentsIsKeptAndReadBack() throws IOException {
    var port = new Port();
    var app = started(port);
    app.press("Allow").settle();
    var session = app.state().harness().session();
    var store = new SessionFiles(root.resolve("sessions"), 1_700_000_000_000L, () -> 7L);
    var name = store.name(session.id());
    store.save(name, session, root);
    var back = store.load(name);
    assertThat(back).isEqualTo(Result.ok(new SavedSession(session, root.toString(), 7L)));
    assertThat(
            ((Result.Ok<SavedSession>) back)
                .value()
                .session()
                .agent("a1")
                .orElseThrow()
                .session()
                .items())
        .contains(new Session.Reply("r1", "Wrote HealthCheckExample.java."));
  }
}
