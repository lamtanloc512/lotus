package lotus.agent.codex;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import lotus.agent.AgentEvent;
import lotus.agent.Outgoing;
import lotus.agent.Permissions;
import lotus.agent.RateLimits;
import lotus.agent.Session;
import lotus.agent.Todo;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.assertj.core.api.Assertions;

/**
 * Codex through its app server, which stops to ask: a stand-in server in Python answers the
 * protocol.
 */
class CodexServerTest {

  Path dir;
  Path root;
  CodexServer server;

  @BeforeTry
  void fakeServer() throws IOException {
    dir = Files.createTempDirectory("codex-server");
    root = Files.createDirectory(dir.resolve("project"));
    var script = dir.resolve("fake_codex_app_server.py");
    try (var in = getClass().getResourceAsStream("/fake_codex_app_server.py")) {
      Files.write(script, in.readAllBytes());
    }
    var codex = dir.resolve("codex");
    Files.writeString(codex, "#!/bin/sh\nexec python3 -u \"" + script + "\"\n");
    Files.setPosixFilePermissions(codex, PosixFilePermissions.fromString("rwx------"));
    server = new CodexServer(new Codex(codex));
  }

  @AfterTry
  void clean() throws IOException {
    server.close();
    try (var files = Files.walk(dir)) {
      for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(f);
      }
    }
  }

  private List<AgentEvent> run(String request, Predicate<Permissions.Call> allowed) {
    var events = new ArrayList<AgentEvent>();
    server.run(root, "s1", Outgoing.of(request), Session.Mode.ASK, "", "low", allowed, events::add);
    return events;
  }

  @Example
  void aCommandWaitsForTheUsersYesAndThenRuns() throws IOException {
    var events = run("run it", c -> false);
    assertThat(events)
        .contains(new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"touch made.txt\"}", ""));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Approval("s1", List.of("c1")));
    assertThat(root.resolve("made.txt")).doesNotExist();

    var after = new ArrayList<AgentEvent>();
    server.answer("s1", Map.of("c1", true), after::add);
    assertThat(root.resolve("made.txt")).exists();
    assertThat(after)
        .contains(
            new AgentEvent.ToolResult("c1", "ok", AgentEvent.Outcome.DONE),
            new AgentEvent.FileChanged("made.txt", "", "made\n"),
            new AgentEvent.Text("m1", "hello"),
            new AgentEvent.Usage(13, 2, 3, 1000));
    assertThat(after.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  /**
   * {@code request} run on a thread of its own, its events gathered as they come, once a command is
   * running.
   */
  private Thread running(String request, List<AgentEvent> events) throws InterruptedException {
    var t =
        Thread.ofVirtual()
            .start(() ->
                server.run(
                    root,
                    "s1",
                    Outgoing.of(request),
                    Session.Mode.AUTO,
                    "",
                    "low",
                    c -> true,
                    events::add));
    long deadline = System.nanoTime() + 10_000_000_000L;
    while (events.stream().noneMatch(e -> e instanceof AgentEvent.ToolCall)
        && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
    return t;
  }

  /**
   * A steer goes in with turn/steer, and is read once Codex puts it in the thread; with no turn it
   * is refused.
   */
  @Example
  void aSteerReachesTheRunningTurn() throws Exception {
    var events = new CopyOnWriteArrayList<AgentEvent>();
    var t = running("steer me", events);
    var s = folded("steer me", List.of()).steer("add a test");
    var id = s.waiting().getFirst().id();
    assertThat(server.steer("s1", id, "add a test")).isTrue();
    t.join(10_000);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.Steered(id),
            new AgentEvent.Text("m1", "heard: add a test"),
            new AgentEvent.Finished("", false));
    for (var e : events) {
      s = Session.apply(s, e);
    }
    assertThat(s.items()).contains(new Session.Steer(id, "add a test", true));
    assertThat(s.waiting()).isEmpty();
    assertThat(server.steer("s1", "steer-9", "too late")).isFalse();
  }

  /** A compact turn cannot be steered: the steer is refused and the turn goes on without it. */
  @Example
  void aTurnThatCannotBeSteeredRefusesTheSteer() throws Exception {
    var events = new CopyOnWriteArrayList<AgentEvent>();
    var t = running("steer compact", events);
    assertThat(server.steer("s1", "steer-3", "add a test")).isFalse();
    t.join(10_000);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Steered);
    assertThat(events).contains(new AgentEvent.Text("m1", "heard nothing"));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  private static Session folded(String request, List<AgentEvent> events) {
    var s = Session.start("s1", Session.Mode.ASK).ask(request);
    for (var e : events) {
      s = Session.apply(s, e);
    }
    return s;
  }

  private static AgentEvent within(AgentEvent e) {
    return new AgentEvent.Within("th2", e);
  }

  /**
   * A sub-agent's thread speaks before its spawn ends and finishes after the turn's own thread:
   * everything it does is reported as its own, in order, and the run ends only when it has.
   */
  @Example
  void aSubAgentsWorkIsItsOwnAndTheRunWaitsForIt() {
    var events = run("spawn a helper", c -> false);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.SubAgent(
                "th2", "", "", "Write the test", "gpt-x", Session.AgentState.RUNNING, ""),
            new AgentEvent.SubAgent(
                "th2", "Ada", "worker", "", "gpt-x", Session.AgentState.RUNNING, ""),
            within(new AgentEvent.ToolCall("c2", "execute", "{\"command\":\"mvn test\"}", "")),
            within(new AgentEvent.ToolResult("c2", "BUILD SUCCESS", AgentEvent.Outcome.DONE)),
            within(new AgentEvent.Text("cm1", "Tests pass.")),
            new AgentEvent.Text("m1", "I spawned 1 agent."),
            new AgentEvent.Usage(13, 2, 3, 1000),
            within(new AgentEvent.Usage(55, 0, 5, 1000)),
            within(new AgentEvent.Finished("", false)),
            new AgentEvent.Finished("", false));
    assertThat(events).filteredOn(e -> e instanceof AgentEvent.Finished).hasSize(1);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.ToolCall);
    var s = folded("spawn a helper", events);
    var ada = s.agent("th2").orElseThrow();
    assertThat(List.of(ada.label(), ada.role(), ada.task(), ada.model()))
        .containsExactly("Ada", "worker", "Write the test", "gpt-x");
    assertThat(ada.state()).isEqualTo(Session.AgentState.DONE);
    assertThat(ada.session().items())
        .filteredOn(i -> !(i instanceof Session.Call))
        .containsExactly(
            new Session.Tool(
                "c2",
                "execute",
                "{\"command\":\"mvn test\"}",
                "",
                Session.ToolState.DONE,
                "BUILD SUCCESS"),
            new Session.Reply("cm1", "Tests pass."));
    assertThat(s.items())
        .filteredOn(i -> !(i instanceof Session.Call))
        .hasSize(3)
        .last()
        .isEqualTo(new Session.Reply("m1", "I spawned 1 agent."));
    assertThat(s.usage().context()).isEqualTo(13);
  }

  /**
   * A child that speaks of the thread that started it adds no sub-agent: the session is never its
   * own sub-agent.
   */
  @Example
  void aChildSpeakingOfItsParentAddsNoSubAgent() {
    var events = run("spawn a helper to tell root", c -> false);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Within(var _, AgentEvent.SubAgent _));
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.SubAgent a && a.id().equals("th1"));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    var s = folded("spawn a helper to tell root", events);
    assertThat(s.agents()).extracting(Session.SubAgent::id).containsExactly("th2");
    assertThat(s.agent("th2").orElseThrow().session().agents()).isEmpty();
  }

  /**
   * A call a sub-agent asks about waits for the user like the agent's own, and the answer reaches
   * its thread.
   */
  @Example
  void aSubAgentsQuestionIsTheUsersAndTheAnswerGoesBack() {
    var events = run("spawn and ask", c -> false);
    assertThat(events)
        .contains(
            within(new AgentEvent.ToolCall("c3", "execute", "{\"command\":\"make clean\"}", "")));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Approval("s1", List.of("c3")));
    var s = folded("spawn and ask", events);
    assertThat(s.phase()).isEqualTo(Session.Phase.ASKING);
    assertThat(s.asking()).extracting(Session.Tool::call).containsExactly("c3");

    var after = new ArrayList<AgentEvent>();
    server.answer("s1", Map.of("c3", true), after::add);
    assertThat(after)
        .containsSubsequence(
            within(new AgentEvent.ToolResult("c3", "cleaned", AgentEvent.Outcome.DONE)),
            within(new AgentEvent.Finished("", false)),
            new AgentEvent.Finished("", false));
    var done = s.answered();
    for (var e : after) {
      done = Session.apply(done, e);
    }
    assertThat(done.agent("th2").orElseThrow().state()).isEqualTo(Session.AgentState.DONE);
    assertThat(done.busy()).isFalse();
  }

  /**
   * A sub-agent whose end never comes does not hold the run open: once all is quiet, its thread is
   * asked.
   */
  @Example
  void aSilentSubAgentIsAskedAboutOnceAllIsQuiet() {
    var quick = new CodexServer(new Codex(dir.resolve("codex")), Duration.ofMillis(200));
    try {
      var events = new ArrayList<AgentEvent>();
      quick.run(
          root,
          "s1",
          Outgoing.of("spawn silent"),
          Session.Mode.ASK,
          "",
          "low",
          c -> false,
          events::add);
      assertThat(events)
          .containsSubsequence(
              within(new AgentEvent.Text("cm1", "Tests pass.")),
              AgentEvent.SubAgent.state("th2", Session.AgentState.DONE),
              new AgentEvent.Finished("", false));
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    } finally {
      quick.close();
    }
  }

  @Example
  void spawnsAreReadFromEveryShape() throws IOException {
    var json = new ObjectMapper();
    var started =
        json.readTree(
            "{\"method\":\"thread/started\",\"params\":{\"thread\":{\"id\":\"k\",\"agentNickname\":"
                + "\"Bo\",\"source\":{\"subAgent\":{\"thread_spawn\":{\"parent_thread_id\":\"th1\",\"depth\":1,"
                + "\"agent_role\":\"explorer\"}}}}}}");
    assertThat(AppServerEvents.thread(started)).isEqualTo("th1");
    assertThat(AppServerEvents.spawned(started))
        .containsExactly(new AppServerEvents.Spawn("th1", "k"));
    assertThat(AppServerEvents.read(started, "th1"))
        .containsExactly(
            new AppServerEvents.Agent(
                new AgentEvent.SubAgent(
                    "k", "Bo", "explorer", "", "", Session.AgentState.RUNNING, "")));
    assertThat(AppServerEvents.read(started, "other")).isEmpty();
    var activity =
        json.readTree(
            "{\"method\":\"item/completed\",\"params\":{\"threadId\":\"th1\",\"item\":{"
                + "\"type\":\"subAgentActivity\",\"id\":\"a\",\"kind\":\"started\",\"agentThreadId\":\"v2\","
                + "\"agentPath\":\"/root/health_check\",\"model\":\"m\"}}}");
    assertThat(AppServerEvents.spawned(activity))
        .containsExactly(new AppServerEvents.Spawn("th1", "v2"));
    assertThat(AppServerEvents.read(activity, "th1"))
        .containsExactly(
            new AppServerEvents.Agent(
                new AgentEvent.SubAgent(
                    "v2", "health_check", "", "", "m", Session.AgentState.RUNNING, "")));
    var waited =
        json.readTree(
            "{\"method\":\"item/completed\",\"params\":{\"threadId\":\"th1\",\"item\":{"
                + "\"type\":\"collabAgentToolCall\",\"id\":\"w\",\"tool\":\"wait\",\"status\":\"completed\","
                + "\"senderThreadId\":\"th1\",\"receiverThreadIds\":[\"a\",\"b\"],\"agentsStates\":{\"a\":{\"status\":"
                + "\"completed\",\"message\":\"done\"},\"b\":{\"status\":\"errored\",\"message\":\"quota\"}}}}}");
    assertThat(AppServerEvents.read(waited, "th1"))
        .containsExactly(
            new AppServerEvents.Agent(AgentEvent.SubAgent.state("a", Session.AgentState.DONE)),
            new AppServerEvents.Agent(
                new AgentEvent.SubAgent("b", "", "", "", "", Session.AgentState.FAILED, "quota")));
  }

  /** Any message about sub-agents, of any shape, reads without throwing. */
  @Property
  void anySpawnShapeReadsWithoutThrowing(@ForAll String a, @ForAll String b) throws IOException {
    var json = new ObjectMapper();
    for (var type : List.of("collabAgentToolCall", "subAgentActivity")) {
      var msg = json.createObjectNode().put("method", "item/completed");
      var item =
          msg.putObject("params")
              .put("threadId", a)
              .putObject("item")
              .put("type", type)
              .put("agentThreadId", b)
              .put("tool", b)
              .put("kind", a);
      item.putArray("receiverThreadIds").add(b).add(a);
      item.putObject("agentsStates").putObject(b).put("status", a);
      assertThat(AppServerEvents.read(msg, a)).isNotNull();
      assertThat(AppServerEvents.spawned(msg)).allMatch(s -> !s.child().equals(s.parent()));
    }
  }

  @Example
  void aCommandTheUsersRulesAllowRunsWithoutAsking() {
    var events =
        run("run it", c -> c.tool().equals("execute") && c.command().equals("touch made.txt"));
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(root.resolve("made.txt")).exists();
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void aRefusedPatchLeavesTheFileAndAnAcceptedOneShowsItsDiff() throws IOException {
    Files.writeString(root.resolve("a.txt"), "before\n");
    var events = run("edit a", c -> false);
    assertThat(events)
        .contains(
            new AgentEvent.ToolCall(
                "p1",
                "edit_file",
                "{\"path\":\"a.txt\",\"patches\":[{\"kind\":\"update\",\"diff\":\"@@ -1 +1"
                    + " @@\\n-before\\n+after\\n\"}]}",
                "a.txt"));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Approval("s1", List.of("p1")));
    var refused = new ArrayList<AgentEvent>();
    server.answer("s1", Map.of("p1", false), refused::add);
    assertThat(refused)
        .contains(new AgentEvent.ToolResult("p1", "The user said no.", AgentEvent.Outcome.DENIED));
    assertThat(refused).noneMatch(e -> e instanceof AgentEvent.FileChanged);
    assertThat(Files.readString(root.resolve("a.txt"))).isEqualTo("before\n");

    run("edit a again", c -> false);
    var accepted = new ArrayList<AgentEvent>();
    server.answer("s1", Map.of("p1", true), accepted::add);
    assertThat(accepted).contains(new AgentEvent.FileChanged("a.txt", "before\n", "after\n"));
    assertThat(accepted.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void anEditTheRulesAllowIsAppliedWithoutAsking() throws IOException {
    Files.writeString(root.resolve("a.txt"), "before\n");
    var events = run("edit a", c -> c.tool().equals("edit_file") && c.path().equals("a.txt"));
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(events).contains(new AgentEvent.FileChanged("a.txt", "before\n", "after\n"));
  }

  @Example
  void stoppingWhileItAsksEndsTheTurnAndTheNextRequestRuns() {
    run("run it", c -> false);
    server.stop("s1");
    var next = run("say hello", c -> false);
    assertThat(next).contains(new AgentEvent.Text("m2", "hello"));
    assertThat(next.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(root.resolve("made.txt")).doesNotExist();
  }

  @Example
  void anAppServerThatCannotStartIsReported() throws IOException {
    var gone = new CodexServer(new Codex(dir.resolve("missing")));
    var events = new ArrayList<AgentEvent>();
    gone.run(root, "s1", Outgoing.of("hi"), Session.Mode.ASK, "", "low", c -> false, events::add);
    assertThat(events).hasSize(1);
    assertThat(events.getFirst())
        .isInstanceOfSatisfying(
            AgentEvent.Finished.class, f -> assertThat(f.error()).startsWith("Codex: "));
  }

  /** A 401 inside a folder's name or a longer number is not a refused account; a 401 status is. */
  @Property
  void onlyAStatusOf401MeansSignedOut(
      @ForAll @IntRange(min = 0, max = 99999) int before,
      @ForAll @IntRange(min = 0, max = 99999) int after) {
    assertThat(
            CodexServer.signedOut(
                "Cannot run program \"/tmp/junit" + before + "401" + after + "/missing\""))
        .isFalse();
    assertThat(CodexServer.signedOut("Cannot run program \"/tmp/401/missing\"")).isFalse();
    assertThat(CodexServer.signedOut("C:\\Temp\\401\\codex.exe not found")).isFalse();
    assertThat(CodexServer.signedOut("unexpected status 401 Unauthorized: Missing bearer"))
        .isTrue();
    assertThat(CodexServer.signedOut("401")).isTrue();
    assertThat(CodexServer.signedOut(null)).isFalse();
  }

  /** Any message, of any shape, reads without throwing; another thread's say nothing. */
  @Property
  void anyMessageReadsWithoutThrowing(@ForAll String text) throws IOException {
    var json = new ObjectMapper();
    assertThat(AppServerEvents.read(json.createObjectNode().put("method", text), "th1"))
        .isNotNull();
    var other =
        json.readTree(
            "{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\"other\","
                + "\"itemId\":\"m\",\"delta\":"
                + json.writeValueAsString(text)
                + "}}");
    assertThat(AppServerEvents.read(other, "th1")).isEmpty();
  }

  @Example
  void thePlanAndAFailedTurnRead() throws IOException {
    var json = new ObjectMapper();
    assertThat(
            AppServerEvents.read(
                json.readTree(
                    "{\"method\":\"turn/plan/updated\",\"params\":{\"threadId\":\"th1\","
                        + "\"plan\":[{\"step\":\"Read\",\"status\":\"completed\"},{\"step\":\"Write\",\"status\":\"inProgress\"}]}}"),
                "th1"))
        .containsExactly(
            new AppServerEvents.Agent(
                new AgentEvent.Todos(
                    List.of(
                        new Todo("Read", Todo.State.DONE), new Todo("Write", Todo.State.ACTIVE)))));
    assertThat(
            AppServerEvents.read(
                json.readTree(
                    "{\"method\":\"turn/completed\",\"params\":{\"threadId\":\"th1\","
                        + "\"turn\":{\"id\":\"t1\",\"status\":\"failed\",\"error\":{\"message\":\"quota\"}}}}"),
                "th1"))
        .containsExactly(new AppServerEvents.Failed("quota", false));
  }

  @Example
  void anAccountsRateLimitsAreReadAsLimits() throws Exception {
    var msg =
        new ObjectMapper()
            .readTree(
                """
                {"method":"account/rateLimits/updated","params":{"rateLimits":{
                "primary":{"usedPercent":42,"windowDurationMins":300,"resetsAt":1796900000},
                "secondary":{"usedPercent":7,"windowDurationMins":10080,"resetsAt":null}}}}\
                """);
    Assertions.assertThat(AppServerEvents.read(msg, "th1"))
        .containsExactly(
            new AppServerEvents.Agent(
                new AgentEvent.Limits(
                    Codex.NAME,
                    new RateLimits(
                        List.of(
                            new RateLimits.Window("primary", "5h", 0.42, 1796900000),
                            new RateLimits.Window("secondary", "Week", 0.07, 0))))));
  }
}
