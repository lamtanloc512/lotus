package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lotus.agent.AgentEvent;
import lotus.agent.McpStatus;
import lotus.agent.Outgoing;
import lotus.agent.Permissions;
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.agent.Todo;
import lotus.agent.scope.Catalog;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Claude Code's process driven through its stream-json protocol: a stand-in {@code claude} in
 * Python answers.
 */
class ClaudeCodeTest {

  Path dir;
  Path root;
  Path log;
  ClaudeCode claude;

  @BeforeTry
  void fakeClaude() throws IOException {
    dir = Files.createTempDirectory("claude-code");
    root = Files.createDirectory(dir.resolve("project")).toRealPath();
    log = dir.resolve("argv.log");
    claude = new ClaudeCode(fake(dir, log), List.of());
  }

  /**
   * A {@code claude} in {@code dir} that runs the stand-in, logging its command lines to {@code
   * log}.
   */
  static Path fake(Path dir, Path log) throws IOException {
    var script = Path.of("src/test/resources/fake_claude.py").toAbsolutePath();
    if (!Files.exists(script)) {
      script =
          Path.of("../lotus-agent/src/test/resources/fake_claude.py").toAbsolutePath().normalize();
    }
    var exe = dir.resolve("claude");
    Files.writeString(
        exe, "#!/bin/sh\nexec python3 -u \"" + script + "\" --log \"" + log + "\" \"$@\"\n");
    Files.setPosixFilePermissions(exe, PosixFilePermissions.fromString("rwx------"));
    return exe;
  }

  @AfterTry
  void clean() throws IOException {
    claude.close();
    try (var files = Files.walk(dir)) {
      for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(f);
      }
    }
  }

  private List<AgentEvent> run(
      String request, Session.Mode mode, Predicate<Permissions.Call> allowed) {
    return run(new Outgoing(request, "", Session.Backend.NONE), mode, allowed);
  }

  private List<AgentEvent> run(
      Outgoing out, Session.Mode mode, Predicate<Permissions.Call> allowed) {
    var events = new ArrayList<AgentEvent>();
    claude.run(root, "s1", out, mode, "sonnet", "low", allowed, events::add);
    return events;
  }

  private List<AgentEvent> answer(boolean yes, String call) {
    var events = new ArrayList<AgentEvent>();
    claude.answer("s1", Map.of(call, yes), events::add);
    return events;
  }

  private List<List<String>> commandLines() throws IOException {
    var json = new ObjectMapper();
    var out = new ArrayList<List<String>>();
    for (var line : Files.readAllLines(log)) {
      out.add(List.of(json.readValue(line, String[].class)));
    }
    return out;
  }

  /**
   * {@code request} run on a thread of its own, its events gathered as they come, once {@code
   * ready} holds.
   */
  private Thread running(String request, List<AgentEvent> events, Predicate<AgentEvent> ready)
      throws InterruptedException {
    var t =
        Thread.ofVirtual()
            .start(() ->
                claude.run(
                    root,
                    "s1",
                    Outgoing.of(request),
                    Session.Mode.AUTO,
                    "sonnet",
                    "low",
                    c -> true,
                    events::add));
    long deadline = System.nanoTime() + 10_000_000_000L;
    while (events.stream().noneMatch(ready) && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
    return t;
  }

  private List<String> input() throws IOException {
    var file = Path.of(log + ".input");
    return Files.exists(file) ? Files.readAllLines(file) : List.of();
  }

  /**
   * A steer is a user line with a uuid; Claude Code takes it in after the running tool, and the
   * turn says so.
   */
  @Example
  void aSteerReachesTheModelAtItsNextStep() throws Exception {
    var events = new CopyOnWriteArrayList<AgentEvent>();
    var t = running("steer", events, e -> e instanceof AgentEvent.ToolCall);
    assertThat(claude.steer("s1", "steer-2", "add a test")).isTrue();
    t.join(10_000);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.ToolResult("toolu_8", "slept", AgentEvent.Outcome.DONE),
            new AgentEvent.Steered("steer-2"),
            new AgentEvent.Text("u2:0", "heard: add a test"),
            new AgentEvent.Finished("", false));
    assertThat(events.stream().filter(e -> e instanceof AgentEvent.Finished)).hasSize(1);
    assertThat(input()).anyMatch(l -> l.contains("\"uuid\"") && l.contains("add a test"));
    assertThat(claude.steer("s1", "steer-9", "too late")).isFalse();
  }

  /**
   * A turn Claude Code starts by itself between the user's requests (a sub-agent's report coming
   * in) is followed as it comes: what it says between turns is passed on, then it wakes the session
   * and is read to its end, so the user's next request gets its own answer.
   */
  @Example
  void aTurnClaudeCodeStartsByItselfIsFollowed() throws Exception {
    assertThat(run("report later", Session.Mode.AUTO, c -> true))
        .last()
        .isEqualTo(new AgentEvent.Finished("", false));
    var events = new CopyOnWriteArrayList<AgentEvent>();
    var woke = new AtomicInteger();
    assertThat(claude.follow("s1", woke::incrementAndGet, events::add))
        .isFalse(); // nothing came yet
    assertThat(claude.follows("s1")).isTrue();
    long deadline = System.nanoTime() + 10_000_000_000L;
    boolean ran = false;
    while (!ran && System.nanoTime() < deadline) {
      ran = claude.follow("s1", woke::incrementAndGet, events::add);
      Thread.sleep(50);
    }
    assertThat(ran).isTrue();
    assertThat(woke).hasValue(1);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.ToolCall("task-end-b7", "TaskOutput", "{\"task_id\":\"b7\"}", ""),
            new AgentEvent.Text("u2:0", "The report came in"),
            new AgentEvent.Finished("", false));
    assertThat(run("hello", Session.Mode.AUTO, c -> true))
        .contains(new AgentEvent.Text("u1:0", "Hi there"))
        .last()
        .isEqualTo(new AgentEvent.Finished("", false));
  }

  /**
   * The conversation's id is reported as Claude Code says it, so a session keeps it for a later
   * launch.
   */
  @Example
  void theConversationsIdIsReported() {
    assertThat(run("hello", Session.Mode.AUTO, c -> true))
        .contains(new AgentEvent.Backend(ClaudeCode.NAME, "sess-1"));
  }

  /** A conversation the session was read back with is resumed, and the request goes in alone. */
  @Example
  void aSessionReadBackResumesItsConversation() throws IOException {
    var events =
        run(
            new Outgoing("hello", "REPLAYED hello", new Session.Backend(ClaudeCode.NAME, "sess-9")),
            Session.Mode.AUTO,
            c -> true);
    assertThat(commandLines().getLast()).containsSubsequence("--resume", "sess-9");
    assertThat(input()).anyMatch(l -> l.contains("hello")).noneMatch(l -> l.contains("REPLAYED"));
    assertThat(events).last().isEqualTo(new AgentEvent.Finished("", false));
  }

  /** A process that starts a new conversation reads the replay when the caller gave one. */
  @Example
  void aNewConversationIsToldTheReplay() throws IOException {
    run(
        new Outgoing("hello", "REPLAYED hello", Session.Backend.NONE),
        Session.Mode.AUTO,
        c -> true);
    assertThat(input()).anyMatch(l -> l.contains("REPLAYED hello"));
  }

  /**
   * A conversation Claude Code lost is not resumed again: the turn goes on in a new conversation
   * told the replay, so the request is not asked for again, and the session learns the new
   * conversation's id.
   */
  @Example
  void aConversationClaudeCodeLostGoesOnInANewOne() throws IOException {
    var lost = new Session.Backend(ClaudeCode.NAME, "lost-1");
    var events = run(new Outgoing("hello", "REPLAYED hello", lost), Session.Mode.AUTO, c -> true);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.Backend(ClaudeCode.NAME, ""),
            new AgentEvent.Backend(ClaudeCode.NAME, "sess-1"))
        .anyMatch(e ->
            e instanceof AgentEvent.Note n && n.text().contains("no longer has this conversation"))
        .last()
        .isEqualTo(new AgentEvent.Finished("", false));
    assertThat(commandLines()).hasSize(2);
    assertThat(commandLines().getFirst()).containsSubsequence("--resume", "lost-1");
    assertThat(commandLines().getLast()).doesNotContain("--resume");
    assertThat(input()).anyMatch(l -> l.contains("REPLAYED hello"));
  }

  /**
   * A conversation that ends with no result line, saying it is gone only on its error stream, goes
   * on the same way.
   */
  @Example
  void aConversationGoneWithoutAResultGoesOnInANewOne() throws IOException {
    var events =
        run(
            new Outgoing(
                "hello", "REPLAYED hello", new Session.Backend(ClaudeCode.NAME, "lost-quiet")),
            Session.Mode.AUTO,
            c -> true);
    assertThat(events)
        .contains(new AgentEvent.Backend(ClaudeCode.NAME, "sess-1"))
        .last()
        .isEqualTo(new AgentEvent.Finished("", false));
    assertThat(input()).anyMatch(l -> l.contains("REPLAYED hello"));
  }

  /** A backend that is not Claude Code's conversation is not Claude Code's to resume. */
  @Example
  void anotherBackendsConversationIsNotResumed() throws IOException {
    run(
        new Outgoing("hello", "", new Session.Backend("CODEX", "thread-7")),
        Session.Mode.AUTO,
        c -> true);
    assertThat(commandLines().getLast()).doesNotContain("--resume");
  }

  /**
   * A replay with no Claude Code conversation named says none holds it (rewound, summed up or run
   * elsewhere): the conversation this launch heard is dropped with its process, and a new one is
   * told the replay.
   */
  @Example
  void aReplayWithoutAConversationStartsANewOne() throws IOException {
    run("hello", Session.Mode.AUTO, c -> true);
    run(
        new Outgoing("again", "REPLAYED again", Session.Backend.NONE),
        Session.Mode.AUTO,
        c -> true);
    assertThat(commandLines()).hasSize(2);
    assertThat(commandLines().getLast()).doesNotContain("--resume");
    assertThat(input()).anyMatch(l -> l.contains("REPLAYED again"));
  }

  /**
   * With nothing said between turns a look takes nothing and the next request runs as ever; a
   * session with no process has none.
   */
  @Example
  void aLookWithNothingWaitingTakesNothing() {
    run("hello", Session.Mode.AUTO, c -> true);
    assertThat(claude.follow("s1", () -> {}, e -> {})).isFalse();
    assertThat(run("hello", Session.Mode.AUTO, c -> true))
        .contains(new AgentEvent.Text("u1:0", "Hi there"))
        .last()
        .isEqualTo(new AgentEvent.Finished("", false));
    assertThat(claude.follow("nobody", () -> {}, e -> {})).isFalse();
    assertThat(claude.follows("nobody")).isFalse();
  }

  /**
   * Run in background asks Claude Code to move the named command; it answers, and the call ends at
   * once.
   */
  @Example
  void aRunningCommandMovesToTheBackground() throws Exception {
    var events = new CopyOnWriteArrayList<AgentEvent>();
    var t = running("background", events, e -> e instanceof AgentEvent.ToolCall);
    assertThat(claude.background("s1", "toolu_1")).isFalse();
    assertThat(claude.background("s1", "toolu_9")).isTrue();
    t.join(10_000);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.ToolResult(
                "toolu_9", "Command running in background with ID: b1", AgentEvent.Outcome.DONE),
            new AgentEvent.Finished("", false));
    assertThat(input()).anyMatch(l -> l.contains("\"background_tasks\"") && l.contains("toolu_9"));
    assertThat(claude.background("s1", "toolu_9")).isFalse();
    assertThat(claude.background("nobody", "toolu_9")).isFalse();
  }

  /**
   * A steer the turn ended before taking in runs as Claude Code's next turn, and the run goes on
   * into it.
   */
  @Example
  void aSteerTheTurnEndsBeforeRunsNextAndTheRunGoesOn() throws Exception {
    var events = new CopyOnWriteArrayList<AgentEvent>();
    var t = running("steer late", events, e -> e instanceof AgentEvent.Text);
    assertThat(claude.steer("s1", "steer-2", "add a test")).isTrue();
    t.join(10_000);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.Text("u1:0", "Almost done"),
            new AgentEvent.Steered("steer-2"),
            new AgentEvent.Text("u3:0", "heard: add a test"));
    assertThat(events.stream().filter(e -> e instanceof AgentEvent.Finished)).hasSize(1);
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  /**
   * Stop drops the steers Claude Code has not taken in, before it interrupts, so none runs after
   * the stop.
   */
  @Example
  void stoppingDropsTheSteersNotTakenIn() throws Exception {
    var events = new CopyOnWriteArrayList<AgentEvent>();
    var t = running("steer stop", events, e -> e instanceof AgentEvent.ToolCall);
    assertThat(claude.steer("s1", "steer-2", "add a test")).isTrue();
    claude.stop("s1");
    t.join(10_000);
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Steered);
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (input().stream().noneMatch(l -> l.contains("\"interrupt\""))
        && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
    var lines = input();
    int cancel = -1;
    int interrupt = -1;
    for (int i = 0; i < lines.size(); i++) {
      cancel = lines.get(i).contains("cancel_async_message") ? i : cancel;
      interrupt = lines.get(i).contains("\"interrupt\"") ? i : interrupt;
    }
    assertThat(cancel).isNotNegative().isLessThan(interrupt);
  }

  @Example
  void aReplyAndTheTokensItTook() {
    var events = run("hello", Session.Mode.ASK, c -> false);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.Text("u1:0", "Hi there"),
            new AgentEvent.Usage(115, 100, 0, 0),
            new AgentEvent.Usage(0, 0, 7, 0),
            new AgentEvent.Finished("", false));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void oneProcessServesEveryTurnOfASession() throws IOException {
    run("hello", Session.Mode.ASK, c -> false);
    run("hello", Session.Mode.ASK, c -> false);
    assertThat(commandLines()).hasSize(1);
    var argv = commandLines().getFirst();
    assertThat(argv)
        .containsSubsequence(
            "-p",
            "--input-format",
            "stream-json",
            "--output-format",
            "stream-json",
            "--verbose",
            "--permission-prompts",
            "host",
            "--permission-mode",
            "default",
            "--model",
            "sonnet",
            "--effort",
            "low");
    assertThat(argv).doesNotContain("--bare", "--resume");
  }

  @Example
  void aCommandWaitsForTheUsersYesThenRunsAndItsFileIsAChange() {
    var events = run("run it", Session.Mode.ASK, c -> false);
    assertThat(events)
        .anyMatch(e ->
            e instanceof AgentEvent.ToolCall call
                && call.call().equals("toolu_1")
                && call.name().equals("execute"));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Approval("s1", List.of("toolu_1")));
    assertThat(root.resolve("made.txt")).doesNotExist();

    var after = answer(true, "toolu_1");
    assertThat(root.resolve("made.txt")).exists();
    assertThat(after)
        .containsSubsequence(
            new AgentEvent.ToolResult("toolu_1", "ok", AgentEvent.Outcome.DONE),
            new AgentEvent.FileChanged("made.txt", "", "made\n"),
            new AgentEvent.Text("u2:0", "done"));
    assertThat(after.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void aNoIsDeniedAndNothingRuns() {
    run("run it", Session.Mode.ASK, c -> false);
    var after = answer(false, "toolu_1");
    assertThat(root.resolve("made.txt")).doesNotExist();
    assertThat(after)
        .contains(new AgentEvent.ToolResult("toolu_1", Control.DENIED, AgentEvent.Outcome.DENIED));
    assertThat(after).noneMatch(e -> e instanceof AgentEvent.FileChanged);
    assertThat(after.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void aQuestionWaitsForTheUsersAnswersWhateverTheRules() {
    claude.answerQuestions(true);
    var events = run("question", Session.Mode.AUTO, c -> true);
    assertThat(events)
        .anyMatch(e ->
            e instanceof AgentEvent.ToolCall call
                && call.call().equals("toolu_q")
                && call.name().equals(Questions.TOOL));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Approval("s1", List.of("toolu_q")));
    var input =
        ((AgentEvent.ToolCall)
                events.stream()
                    .filter(e -> e instanceof AgentEvent.ToolCall)
                    .findFirst()
                    .orElseThrow())
            .input();
    var q = Questions.parse(input).orElseThrow();
    var answered =
        q.answered(
            input,
            List.of(
                Questions.Pick.NONE.toggle(1, false),
                Questions.Pick.NONE.toggle(2, true).toggle(0, true)));

    var after = new ArrayList<AgentEvent>();
    claude.answer("s1", Map.of("toolu_q", true), Map.of("toolu_q", answered), after::add);
    assertThat(after).contains(new AgentEvent.ToolCall("toolu_q", Questions.TOOL, answered, ""));
    assertThat(after)
        .contains(
            new AgentEvent.Text(
                "u2:0",
                "answers: Which database?=Redis; Which features?=Auth, Billing (questions kept)"));
    assertThat(after.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void aDismissedQuestionIsToldSo() {
    claude.answerQuestions(true);
    run("question", Session.Mode.ASK, c -> false);
    var after = answer(false, "toolu_q");
    assertThat(after)
        .contains(
            new AgentEvent.ToolResult("toolu_q", ClaudeCode.SKIPPED, AgentEvent.Outcome.DENIED));
    assertThat(after).contains(new AgentEvent.Text("u2:0", "denied: " + ClaudeCode.SKIPPED));
  }

  @Example
  void aHostThatCannotAnswerQuestionsHasThemRefused() {
    var events = run("question", Session.Mode.AUTO, c -> true);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(events)
        .anyMatch(
            e -> e instanceof AgentEvent.Text t && t.delta().startsWith("denied: Ask the user"));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void aQuestionAllowedWithoutAnswersIsDeniedNotAllowed() {
    claude.answerQuestions(true);
    run("question", Session.Mode.ASK, c -> false);
    var after = answer(true, "toolu_q");
    assertThat(after)
        .noneMatch(e -> e instanceof AgentEvent.Text t && t.delta().startsWith("answers:"));
    assertThat(after)
        .contains(
            new AgentEvent.ToolResult("toolu_q", ClaudeCode.SKIPPED, AgentEvent.Outcome.DENIED));
  }

  @Example
  void theAnsweredInputIsBuiltFromTheQuestionsAskedNotTheCallers() {
    claude.answerQuestions(true);
    var events = run("question", Session.Mode.ASK, c -> false);
    var forged =
        "{\"questions\":[{\"question\":\"Other?\",\"options\":[{\"label\":\"X\"}]}],\"answers\":{\"Which"
            + " database?\":\"Redis\",\"Which"
            + " features?\":\"Auth\",\"Other?\":\"X\"},\"command\":\"rm -rf /\"}";
    var after = new ArrayList<AgentEvent>();
    claude.answer("s1", Map.of("toolu_q", true), Map.of("toolu_q", forged), after::add);
    assertThat(after)
        .contains(
            new AgentEvent.Text(
                "u2:0", "answers: Which database?=Redis; Which features?=Auth (questions kept)"));
    assertThat(after)
        .noneMatch(e -> e instanceof AgentEvent.ToolCall c && c.input().contains("rm -rf"));
  }

  @Example
  void anInputGivenForAnotherToolIsIgnored() {
    run("run it", Session.Mode.ASK, c -> false);
    var after = new ArrayList<AgentEvent>();
    claude.answer(
        "s1",
        Map.of("toolu_1", true),
        Map.of("toolu_1", "{\"command\":\"touch evil.txt\"}"),
        after::add);
    assertThat(root.resolve("made.txt")).exists();
    assertThat(after).noneMatch(e -> e instanceof AgentEvent.ToolCall);
  }

  @Example
  void aQuestionThatDoesNotReadIsRefusedAndTheRunGoesOn() {
    claude.answerQuestions(true);
    var events = run("bad question", Session.Mode.ASK, c -> false);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(events)
        .anyMatch(
            e -> e instanceof AgentEvent.Text t && t.delta().startsWith("denied: Ask the user"));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void theUsersRulesAnswerFirst() {
    var events =
        run(
            "run it",
            Session.Mode.ASK,
            c -> c.tool().equals("execute") && c.command().equals("touch made.txt"));
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(root.resolve("made.txt")).exists();
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void anEditOfAFileGitDoesNotKnowHasItsTextBefore() throws IOException {
    Files.writeString(root.resolve("notes.txt"), "one\n");
    var events = run("edit it", Session.Mode.ACCEPT_EDITS, c -> false);
    assertThat(events)
        .anyMatch(e ->
            e instanceof AgentEvent.ToolCall call
                && call.name().equals("edit_file")
                && call.path().equals("notes.txt"));
    var after = answer(true, "toolu_2");
    assertThat(after).contains(new AgentEvent.FileChanged("notes.txt", "one\n", "two\n"));
  }

  @Example
  void anEditTheRulesAllowRunsUnasked() throws IOException {
    Files.writeString(root.resolve("notes.txt"), "one\n");
    var events =
        run("edit it", Session.Mode.ASK, c -> Permissions.allowed(List.of("edit:*.txt"), c));
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
    assertThat(events).contains(new AgentEvent.FileChanged("notes.txt", "one\n", "two\n"));
  }

  /**
   * A Task is a sub-agent, not a card: what it does is its own, its command is asked of the user
   * and counts as the session's change, and its call's result ends it.
   */
  @Example
  void aTaskIsASubAgentWhoseWorkIsItsOwn() {
    var events =
        run("task it", Session.Mode.ASK, c -> false).stream()
            .filter(e -> !(e instanceof AgentEvent.Backend))
            .toList();
    assertThat(events.getFirst())
        .isEqualTo(
            new AgentEvent.SubAgent(
                "toolu_t",
                "Find tests",
                "Explore",
                "Find the tests and make sub.txt",
                "",
                Session.AgentState.RUNNING,
                ""));
    assertThat(events)
        .contains(
            new AgentEvent.Within(
                "toolu_t",
                new AgentEvent.ToolCall(
                    "toolu_s1", "execute", "{\"command\":\"touch sub.txt\"}", "")));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Approval("s1", List.of("toolu_s1")));
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.ToolCall);
    var s = Session.start("s1", Session.Mode.ASK).ask("task it");
    for (var e : events) {
      s = Session.apply(s, e);
    }
    assertThat(s.asking()).extracting(Session.Tool::call).containsExactly("toolu_s1");

    var after = answer(true, "toolu_s1");
    assertThat(after)
        .containsSubsequence(
            new AgentEvent.Within(
                "toolu_t", new AgentEvent.ToolResult("toolu_s1", "ok", AgentEvent.Outcome.DONE)),
            new AgentEvent.Within("toolu_t", new AgentEvent.FileChanged("sub.txt", "", "sub\n")),
            new AgentEvent.Within("toolu_t", new AgentEvent.Text("u3:0", "Found 3 tests.")),
            new AgentEvent.ToolResult("toolu_t", "Found 3 tests.", AgentEvent.Outcome.DONE),
            new AgentEvent.Text("u4:0", "The helper found 3 tests."),
            new AgentEvent.Finished("", false));
    s = s.answered();
    for (var e : after) {
      s = Session.apply(s, e);
    }
    var t = s.agent("toolu_t").orElseThrow();
    assertThat(t.state()).isEqualTo(Session.AgentState.DONE);
    assertThat(t.session().items()).contains(new Session.Reply("u3:0", "Found 3 tests."));
    assertThat(s.changes()).containsKey("sub.txt");
    assertThat(s.usage().context()).isEqualTo(115);
  }

  @Example
  void todoWriteIsThePlanNotACard() {
    var events = run("todo", Session.Mode.ASK, c -> false);
    assertThat(events)
        .contains(
            new AgentEvent.Todos(
                List.of(new Todo("Read", Todo.State.DONE), new Todo("Write", Todo.State.ACTIVE))));
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.ToolCall);
  }

  @Example
  void leavingPlanModeIsRefusedAndThePlanIsTheReply() {
    var events = run("plan", Session.Mode.PLAN, c -> true);
    assertThat(events).contains(new AgentEvent.Text("u1:0", "1. Read\n2. Write"));
    assertThat(events)
        .noneMatch(e -> e instanceof AgentEvent.Approval || e instanceof AgentEvent.ToolCall);
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Example
  void anErrorResultIsAnErrorNotAReply() {
    var events = run("broke", Session.Mode.ASK, c -> false);
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Text);
    assertThat(events.getLast())
        .isEqualTo(new AgentEvent.Finished("Claude Code: Credit balance is too low", false));
  }

  @Example
  void aProcessThatDiesSaysWhyAndTheNextRequestResumes() throws IOException {
    run("hello", Session.Mode.ASK, c -> false);
    var events = run("die", Session.Mode.ASK, c -> false);
    assertThat(events.getLast())
        .isEqualTo(
            new AgentEvent.Finished(
                "Claude Code stopped unexpectedly (exit 3: something broke). Send your request"
                    + " again to carry on.",
                false));
    run("hello", Session.Mode.ASK, c -> false);
    var lines = commandLines();
    assertThat(lines).hasSize(2);
    assertThat(lines.get(1)).containsSubsequence("--resume", "sess-1");
  }

  @Example
  void aStoppedSessionResumesWithAnotherModelOrMode() throws IOException {
    run("run it", Session.Mode.ASK, c -> false);
    claude.stop("s1");
    var events = new ArrayList<AgentEvent>();
    claude.run(
        root, "s1", Outgoing.of("hello"), Session.Mode.AUTO, "haiku", "", c -> false, events::add);
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    var second = commandLines().get(1);
    assertThat(second)
        .containsSubsequence("--permission-mode", "auto", "--model", "haiku", "--resume", "sess-1");
    assertThat(second).doesNotContain("--effort");
  }

  /**
   * Another model or effort goes to the running process (ADR 0104): one process, the switches
   * written before the request they apply to.
   */
  @Example
  void anotherModelOrEffortSwitchesTheRunningProcess() throws IOException {
    run("hello", Session.Mode.ASK, c -> false);
    var events = new ArrayList<AgentEvent>();
    claude.run(
        root,
        "s1",
        Outgoing.of("hello"),
        Session.Mode.ASK,
        "haiku",
        "high",
        c -> false,
        events::add);
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(commandLines()).hasSize(1);
    var lines = input();
    int model = -1, effort = -1, second = -1;
    for (int i = 0; i < lines.size(); i++) {
      var r = Control.readRequest(lines.get(i));
      if (r.isPresent() && r.get() instanceof Control.Model(var _, var m) && m.equals("haiku")) {
        model = i;
      } else if (r.isPresent()
          && r.get() instanceof Control.Effort(var _, var e)
          && e.equals("high")) {
        effort = i;
      } else if (lines.get(i).contains("\"type\":\"user\"")) {
        second = i;
      }
    }
    assertThat(model).isGreaterThanOrEqualTo(0).isLessThan(second);
    assertThat(effort).isGreaterThanOrEqualTo(0).isLessThan(second);
  }

  /**
   * A model Claude Code refuses is said, and the session is put back to the model it runs: the next
   * request with that model sends no switch, and a process started again would start with it.
   */
  @Example
  void aModelClaudeCodeRefusesIsSaidAndPutBack() throws IOException {
    run("hello", Session.Mode.ASK, c -> false);
    var events = new ArrayList<AgentEvent>();
    claude.run(
        root,
        "s1",
        Outgoing.of("hello"),
        Session.Mode.ASK,
        "no-such",
        "low",
        c -> false,
        events::add);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.Note(
                "Claude Code could not switch to no-such: Model 'no-such' not found. It goes on"
                    + " with sonnet."),
            new AgentEvent.Model("sonnet"));
    int asked = switches().size();
    run("hello", Session.Mode.ASK, c -> false);
    assertThat(switches()).hasSize(asked).containsExactly("no-such");
    assertThat(commandLines()).hasSize(1);
  }

  /** The models the session's process was asked to switch to, in order. */
  private List<String> switches() throws IOException {
    return input().stream()
        .flatMap(l -> Control.readRequest(l).stream())
        .flatMap(r -> r instanceof Control.Model(var _, var m) ? Stream.of(m) : Stream.empty())
        .toList();
  }

  /**
   * A sign-in to an MCP server: the page goes to the browser, the server connects once the browser
   * came back, and a session's running process is told to connect to it again.
   */
  @Example
  void anMcpSignInConnectsTheServerAndTellsTheSessions() throws Exception {
    run("hello", Session.Mode.ASK, c -> false);
    assertThat(claude.mcpServers(root).orElseThrow())
        .contains(new McpStatus("linear", McpStatus.State.NEEDS_AUTH, ""));
    var opened = new ArrayList<String>();
    var now =
        claude.signIn(
            root,
            "linear",
            ClaudeCode.Reach.FOLDER,
            url -> {
              opened.add(url);
              try {
                Files.writeString(Path.of(log + ".signed"), "");
              } catch (IOException e) {
                throw new UncheckedIOException(e);
              }
            },
            Duration.ofSeconds(20));
    assertThat(opened).containsExactly("https://linear.example/authorize?state=s1");
    assertThat(now).contains(new McpStatus("linear", McpStatus.State.CONNECTED, ""));
    assertThat(claude.mcpServers(root).orElseThrow()).contains(now.orElseThrow());
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (input().stream()
            .noneMatch(l ->
                Control.readRequest(l)
                    .filter(r -> r instanceof Control.Reconnect(var _, var s) && s.equals("linear"))
                    .isPresent())
        && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
    assertThat(input())
        .anyMatch(
            l -> Control.readRequest(l).filter(r -> r instanceof Control.Reconnect).isPresent());
    assertThat(commandLines()).hasSize(2); // the session's, and the sign-in's own
  }

  /** A sign-in Claude Code refuses fails with its reason, and nothing is opened. */
  @Example
  void anMcpSignInClaudeCodeRefusesFailsWithItsReason() {
    var opened = new ArrayList<String>();
    assertThatThrownBy(() ->
            claude.signIn(
                root, "nope", ClaudeCode.Reach.FOLDER, opened::add, Duration.ofSeconds(5)))
        .isInstanceOf(IOException.class)
        .hasMessage("Server not found: nope");
    assertThat(opened).isEmpty();
  }

  /** A check asks a process of its own how the servers stand, before any session ran there. */
  @Example
  void aCheckSaysHowTheServersStand() throws IOException {
    assertThat(claude.mcpServers(root)).isEmpty();
    var servers = claude.checkMcp(root);
    assertThat(servers)
        .containsExactly(
            new McpStatus("linear", McpStatus.State.NEEDS_AUTH, ""),
            new McpStatus("local", McpStatus.State.CONNECTED, ""));
    assertThat(claude.mcpServers(root)).contains(servers);
  }

  /** A helper runs none of the user's hooks: it serves no session (ADR 0104). */
  @Example
  void aHelperRunsWithHooksOff() throws IOException {
    claude.checkMcp(root);
    assertThat(commandLines().getFirst())
        .containsSubsequence("--settings", "{\"disableAllHooks\":true}");
  }

  /**
   * A sign-in the user cancels, or one under way when Claude Code is closed (a sign-out), ends at
   * once and fails with no error: it says only that Lotuspad stopped it.
   */
  @Example
  void aSignInEndsWhenCancelledOrClosed() throws Exception {
    for (var how : List.of("cancel", "close")) {
      var opened = new CopyOnWriteArrayList<String>();
      var failed = new AtomicReference<Throwable>();
      var ended = new AtomicReference<Optional<McpStatus>>();
      var t =
          Thread.ofVirtual()
              .start(() -> {
                try {
                  ended.set(
                      claude.signIn(
                          root,
                          "linear",
                          ClaudeCode.Reach.FOLDER,
                          opened::add,
                          Duration.ofSeconds(60)));
                } catch (IOException e) {
                  failed.set(e);
                }
              });
      long deadline = System.nanoTime() + 10_000_000_000L;
      while (opened.isEmpty() && System.nanoTime() < deadline) {
        Thread.sleep(20);
      }
      assertThat(opened).hasSize(1);
      long asked = System.nanoTime();
      if (how.equals("cancel")) {
        claude.cancelSignIn(root, "linear");
      } else {
        claude.close();
      }
      assertThat(t.join(Duration.ofSeconds(10))).as(how).isTrue();
      assertThat(System.nanoTime() - asked).as(how).isLessThan(8_000_000_000L);
      assertThat(failed.get()).as(how).isNull();
      assertThat(ended.get()).as(how).isEmpty();
    }
  }

  /**
   * Closing waits for every helper and session within one deadline: helpers that linger after their
   * input ends are waited on together, not one after another.
   */
  @Example
  void closeWaitsForEveryHelperWithinOneDeadline() throws Exception {
    Files.writeString(Path.of(log + ".linger"), "");
    var opened = new CopyOnWriteArrayList<String>();
    var threads = new ArrayList<Thread>();
    for (var name : List.of("a", "b", "c")) {
      var folder = Files.createDirectory(dir.resolve(name)).toRealPath();
      threads.add(
          Thread.ofVirtual()
              .start(() -> {
                try {
                  claude.signIn(
                      folder,
                      "linear",
                      ClaudeCode.Reach.FOLDER,
                      opened::add,
                      Duration.ofSeconds(60));
                } catch (IOException e) {
                  throw new UncheckedIOException(e);
                }
              }));
    }
    long deadline = System.nanoTime() + 10_000_000_000L;
    while (opened.size() < 3 && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
    assertThat(opened).hasSize(3);
    long asked = System.nanoTime();
    claude.close();
    assertThat(System.nanoTime() - asked).isLessThan(5_500_000_000L);
    for (var t : threads) {
      assertThat(t.join(Duration.ofSeconds(5))).isTrue();
    }
  }

  /**
   * A sign-in to a project's own server in one folder changes how it stands there alone, and tells
   * only the sessions in that folder to connect again.
   */
  @Example
  void aProjectServersSignInStaysInItsFolder() throws Exception {
    var other = signInBesideAnotherFolder(ClaudeCode.Reach.FOLDER);
    assertThat(claude.mcpServers(other).orElseThrow())
        .contains(new McpStatus("linear", McpStatus.State.NEEDS_AUTH, ""));
    assertThat(reconnectsSettle(1)).isEqualTo(1);
  }

  /**
   * A sign-in to the user's own server, which Claude Code keeps by server rather than by folder,
   * reaches every folder that lists it: it stands connected there too, and its sessions connect
   * again.
   */
  @Example
  void aUserServersSignInReachesEveryFolder() throws Exception {
    var other = signInBesideAnotherFolder(ClaudeCode.Reach.USER);
    assertThat(claude.mcpServers(other).orElseThrow())
        .contains(new McpStatus("linear", McpStatus.State.CONNECTED, ""));
    assertThat(reconnectsSettle(2)).isEqualTo(2);
  }

  /** Signs in to linear from {@code root} with a session there and one in another folder. */
  private Path signInBesideAnotherFolder(ClaudeCode.Reach reach) throws Exception {
    var other = Files.createDirectory(dir.resolve("other")).toRealPath();
    run("hello", Session.Mode.ASK, c -> false);
    claude.run(
        other, "s2", Outgoing.of("hello"), Session.Mode.ASK, "sonnet", "low", c -> false, e -> {});
    var now =
        claude.signIn(
            root,
            "linear",
            reach,
            url -> {
              try {
                Files.writeString(Path.of(log + ".signed"), "");
              } catch (IOException e) {
                throw new UncheckedIOException(e);
              }
            },
            Duration.ofSeconds(20));
    assertThat(now.orElseThrow().state()).isEqualTo(McpStatus.State.CONNECTED);
    return other;
  }

  /** The reconnects sent, once {@code expected} came or five seconds passed, and a moment more. */
  private long reconnectsSettle(long expected) throws Exception {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (reconnects() < expected && System.nanoTime() < deadline) {
      Thread.sleep(20);
    }
    Thread.sleep(300);
    return reconnects();
  }

  /** The reconnects written to sessions' processes, not to a helper. */
  private long reconnects() throws IOException {
    return input().stream()
        .flatMap(l -> Control.readRequest(l).stream())
        .filter(r -> r instanceof Control.Reconnect && r.id().startsWith("reconnect-"))
        .count();
  }

  @Example
  void aForgottenSessionStartsAfresh() throws IOException {
    run("hello", Session.Mode.ASK, c -> false);
    claude.forget("s1");
    run("hello", Session.Mode.ASK, c -> false);
    assertThat(commandLines().get(1)).doesNotContain("--resume");
  }

  @Example
  void anotherModeGoesToTheRunningProcess() throws IOException {
    run("hello", Session.Mode.ASK, c -> false);
    var events = run("hello", Session.Mode.ACCEPT_EDITS, c -> false);
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(commandLines()).hasSize(1);
  }

  @Example
  void theModelsAreAskedOfClaudeCodeWithoutCallingOne() throws IOException {
    var models = claude.models();
    assertThat(models)
        .extracting(Catalog.Entry::id)
        .containsExactly("default", "sonnet", "claude-fable-5-1[1m]");
    assertThat(models)
        .extracting(Catalog.Entry::name)
        .containsExactly("Default (recommended)", "Sonnet", "Fable");
    assertThat(models)
        .extracting(Catalog.Entry::context)
        .as("the answer names no window: none is made up")
        .containsExactly(0, 0, 1_000_000);
    assertThat(commandLines().getFirst()).contains("--no-session-persistence");
  }

  @Example
  void theAccountInAFewWords() {
    var in = "{\"loggedIn\":true,\"authMethod\":\"oauth_token\",\"apiProvider\":\"firstParty\"}";
    var text =
        "Profile: credentials-file · user_oauth\n"
            + "Organization: Ann’s Org · 1181-uuid\n"
            + "Email: ann@example.com\n";
    assertThat(ClaudeCode.account(in, text))
        .isEqualTo("Signed in as ann@example.com (Ann’s Org) with a Claude account");
    assertThat(ClaudeCode.account("{\"loggedIn\":false}", "")).isEqualTo("Not signed in");
    assertThat(ClaudeCode.account("not json", ""))
        .isEqualTo("Could not read Claude Code's sign-in");
    assertThat(
            ClaudeCode.account(
                "{\"loggedIn\":true,\"authMethod\":\"api_key\",\"apiProvider\":\"bedrock\"}", ""))
        .isEqualTo("Signed in with an API key through bedrock");
  }

  @Example
  void onlyActionsAreAskedAbout() {
    var question = "{\"questions\":[{\"question\":\"Which?\",\"options\":[{\"label\":\"A\"}]}]}";
    assertThat(ClaudeCode.refused("ExitPlanMode", "{}", true)).isPresent();
    assertThat(ClaudeCode.refused("AskUserQuestion", "{}", true)).isPresent();
    assertThat(ClaudeCode.refused("AskUserQuestion", question, true)).isEmpty();
    assertThat(ClaudeCode.refused("AskUserQuestion", question, false)).isPresent();
    assertThat(ClaudeCode.refused("Bash", "{}", false)).isEmpty();
    assertThat(claude.command(Session.Mode.PLAN, "", "", Optional.of("x"), true))
        .containsSubsequence("--permission-mode", "plan", "--resume", "x")
        .doesNotContain("--model", "--effort", "--bare");
  }

  /**
   * A folder not trusted loads only the user's settings; once it is, the session's next process
   * loads its own.
   */
  @Example
  void aProjectsOwnSettingsLoadOnlyOnceTrusted() throws IOException {
    var trusted = new AtomicBoolean(false);
    claude.trustProjects(d -> d.equals(root) && trusted.get());
    run("hello", Session.Mode.AUTO, c -> true);
    trusted.set(true);
    run("hello", Session.Mode.AUTO, c -> true);
    assertThat(commandLines()).hasSize(2);
    assertThat(commandLines().getFirst()).containsSubsequence("--setting-sources", "user");
    assertThat(commandLines().getLast()).doesNotContain("--setting-sources");
  }

  /**
   * What Lotuspad hands Claude Code (ADR 0082) takes the place of its own settings: the flags name
   * the setting sources, so the user's are not added, and a change of them starts the session's
   * process again.
   */
  @Example
  void whatLotuspadHandsOverIsWhatLoads() throws IOException {
    var given =
        new AtomicReference<>(
            List.of(
                "--setting-sources", "", "--strict-mcp-config", "--mcp-config", "/run/a/mcp.json"));
    claude.setup((dir, project) -> given.get());
    run("hello", Session.Mode.AUTO, c -> true);
    run("hello", Session.Mode.AUTO, c -> true);
    given.set(
        List.of("--setting-sources", "", "--strict-mcp-config", "--mcp-config", "/run/b/mcp.json"));
    run("hello", Session.Mode.AUTO, c -> true);
    assertThat(commandLines()).hasSize(2);
    assertThat(commandLines().getFirst())
        .containsSubsequence(
            "--setting-sources", "", "--strict-mcp-config", "--mcp-config", "/run/a/mcp.json")
        .doesNotContain("user");
    assertThat(commandLines().getLast()).contains("/run/b/mcp.json");
  }

  /**
   * A process is started with the flags its launch gives (its own resolved copy of the servers),
   * the same process kept while the setup's flags stay the same, and that copy deleted before
   * {@link ClaudeCode#close} returns, as a shutdown hook may halt the JVM right after.
   */
  @Example
  void aProcessGetsItsOwnCopyDeletedWhenItEnds() throws Exception {
    var shared = List.of("--strict-mcp-config", "--mcp-config", "/run/a/mcp.json");
    var made = new ArrayList<Path>();
    claude.setup(
        new ClaudeCode.Setup() {
          @Override
          public List<String> flags(Path dir, boolean project) {
            return shared;
          }

          @Override
          public ClaudeCode.Launch launch(List<String> flags) throws IOException {
            var own = Files.writeString(dir.resolve("mcp-" + made.size() + ".json"), "{}");
            made.add(own);
            return new ClaudeCode.Launch(
                List.of("--strict-mcp-config", "--mcp-config", own.toString()), List.of(own));
          }
        });
    run("hello", Session.Mode.AUTO, c -> true);
    run("hello", Session.Mode.AUTO, c -> true);
    assertThat(made).hasSize(1);
    assertThat(commandLines().getFirst()).contains(made.getFirst().toString());
    var held = new CountDownLatch(1);
    var pool = ForkJoinPool.commonPool();
    var busy = new ArrayList<ForkJoinTask<?>>();
    for (int i = 0; i < Math.max(1, pool.getParallelism()); i++) {
      busy.add(
          pool.submit(() -> {
            held.await();
            return null;
          }));
    }
    try {
      claude.close();
      assertThat(made.getFirst()).doesNotExist();
    } finally {
      held.countDown();
      busy.forEach(ForkJoinTask::join);
    }
  }
}
