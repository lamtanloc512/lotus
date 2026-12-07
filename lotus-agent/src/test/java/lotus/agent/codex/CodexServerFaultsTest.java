package lotus.agent.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lotus.agent.AgentEvent;
import lotus.agent.Outgoing;
import lotus.agent.Patience;
import lotus.agent.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Codex's app server going wrong: dying, going silent, ignoring a stop, not answering. Scripted by
 * the stand-in server.
 */
class CodexServerFaultsTest {

  Path dir;
  Path root;
  CodexServer server;
  Codex cli;

  @BeforeEach
  void fakeServer() throws IOException {
    dir = Files.createTempDirectory("codex-faults");
    root = Files.createDirectory(dir.resolve("project"));
    var script = dir.resolve("fake_codex_app_server.py");
    try (var in = getClass().getResourceAsStream("/fake_codex_app_server.py")) {
      Files.write(script, in.readAllBytes());
    }
    var codex = dir.resolve("codex");
    Files.writeString(
        codex, "#!/bin/sh\nFAKE_CODEX_STATE=\"" + dir + "\" exec python3 -u \"" + script + "\"\n");
    Files.setPosixFilePermissions(codex, PosixFilePermissions.fromString("rwx------"));
    cli = new Codex(codex);
    server =
        new CodexServer(
            cli,
            Duration.ofSeconds(30),
            new Patience(Duration.ofMillis(50), Duration.ofMillis(200), Duration.ofMillis(1500)),
            Duration.ofSeconds(2),
            Duration.ofMillis(400));
  }

  @AfterEach
  void clean() throws IOException {
    server.close();
    try (var files = Files.walk(dir)) {
      for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(f);
      }
    }
  }

  private List<AgentEvent> run(String request) {
    var events = new ArrayList<AgentEvent>();
    server.run(
        root, "s1", Outgoing.of(request), Session.Mode.ASK, "", "low", c -> false, events::add);
    return events;
  }

  private List<String> calls() throws IOException {
    return Files.readAllLines(dir.resolve("fake.log"));
  }

  private static String error(List<AgentEvent> events) {
    return ((AgentEvent.Finished) events.getLast()).error();
  }

  /**
   * A thread is handed Lotuspad's decision on its folder, untrusted until the folder is trusted, so
   * Codex never records one of its own; once it changes, the thread lets go and is loaded again
   * with the new one.
   */
  @Test
  void aThreadIsHandedTheFoldersTrustAndLoadedAgainWhenItChanges() throws IOException {
    var trusted = new AtomicBoolean();
    cli.trustProjects(d -> trusted.get());
    assertThat(run("say hello").getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(run("say hello").getLast()).isEqualTo(new AgentEvent.Finished("", false));
    trusted.set(true);
    assertThat(run("say hello").getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(Files.readAllLines(dir.resolve("trust")))
        .containsExactly("thread/start untrusted", "thread/resume trusted");
    assertThat(calls()).containsSubsequence("thread/unsubscribe", "thread/resume");
  }

  /**
   * A turn that ends before {@code turn/start}'s answer is read leaves its thread idle: the next
   * request runs on the same process at once, never abandoning a turn that already ended.
   */
  @Test
  void aQuickTurnLeavesItsThreadIdleForTheNext() throws IOException {
    for (int i = 0; i < 20; i++) {
      assertThat(run("quick hello").getLast()).isEqualTo(new AgentEvent.Finished("", false));
    }
    assertThat(calls()).filteredOn("initialize"::equals).hasSize(1);
    assertThat(calls()).doesNotContain("thread/resume");
  }

  @Test
  void aProcessThatDiesMidTurnEndsItWithANoticeAndTheNextRequestResumesTheThread()
      throws IOException {
    assertThat(run("say hello").getLast()).isEqualTo(new AgentEvent.Finished("", false));
    var events = run("die now");
    assertThat(events.getLast()).isInstanceOf(AgentEvent.Finished.class);
    assertThat(error(events))
        .contains("Codex's app server stopped unexpectedly")
        .contains("exit 3")
        .contains("fatal: boom")
        .contains("Send your request again")
        .doesNotContain("Exception");
    assertThat(((AgentEvent.Finished) events.getLast()).stopped()).isFalse();

    var next = run("say hello");
    assertThat(next).anyMatch(e -> e instanceof AgentEvent.Text t && t.delta().equals("hello"));
    assertThat(next.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(next).noneMatch(e -> e instanceof AgentEvent.Note);
    assertThat(calls()).contains("thread/resume");
  }

  @Test
  void aThreadCodexCannotResumeIsReplacedAndTheUserToldItIsForgotten() throws IOException {
    run("say hello");
    run("die now");
    Files.delete(dir.resolve("threads")); // Codex lost it
    var next = run("say hello");
    assertThat(next)
        .anyMatch(e -> e instanceof AgentEvent.Note n && n.text().contains("does not remember"));
    assertThat(next.getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  /**
   * A thread a session was read back with that Codex no longer has is replaced, and the new one
   * told the replay.
   */
  @Test
  void aLostThreadIsReplacedByOneToldTheReplay() throws IOException {
    var events = new ArrayList<AgentEvent>();
    server.run(
        root,
        "s1",
        new Outgoing("say hello", "REPLAYED say hello", new Session.Backend(Codex.NAME, "gone")),
        Session.Mode.ASK,
        "",
        "low",
        c -> false,
        events::add);
    assertThat(calls()).containsSubsequence("thread/resume", "thread/start", "turn/start");
    assertThat(Files.readAllLines(dir.resolve("inputs"))).containsExactly("REPLAYED say hello");
    assertThat(events)
        .anyMatch(e -> e instanceof AgentEvent.Note n && n.text().contains("told what was said"))
        .anyMatch(e ->
            e instanceof AgentEvent.Backend b
                && b.name().equals(Codex.NAME)
                && !b.id().equals("gone"));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));

    var next = new ArrayList<AgentEvent>();
    server.run(
        root, "s1", Outgoing.of("say hello"), Session.Mode.ASK, "", "low", c -> false, next::add);
    assertThat(next)
        .noneMatch(e -> e instanceof AgentEvent.Backend); // the same thread: nothing new to keep
    assertThat(Files.readAllLines(dir.resolve("inputs")))
        .containsExactly("REPLAYED say hello", "say hello");
  }

  @Test
  void aSilentBackendIsShownAsWaitingThenGivenUpAndTheNextRequestWorks() {
    var events = run("stall please");
    assertThat(events)
        .anyMatch(
            e -> e instanceof AgentEvent.Status s && s.text().startsWith("Waiting for Codex… "));
    assertThat(error(events))
        .startsWith("Codex said nothing for")
        .endsWith("Send your request again to carry on.");
    assertThat(
            events.indexOf(
                events.stream()
                    .filter(e -> e instanceof AgentEvent.Status)
                    .findFirst()
                    .orElseThrow()))
        .isLessThan(events.size() - 1);
    var next =
        run("say hello"); // the ignored interrupt got the app server ended; this one starts afresh
    assertThat(next.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(next).anyMatch(e -> e instanceof AgentEvent.Text t && t.delta().equals("hello"));
  }

  @Test
  void aMessageThatArrivesClearsTheWaitingStatus() {
    var events = run("say hello");
    assertThat(events).noneMatch(e -> e instanceof AgentEvent.Status);
  }

  @Test
  void stopEndsTheTurnAtOnceEvenWhenCodexIgnoresTheInterruptAndTheNextRequestWorks()
      throws Exception {
    var events = new ArrayList<AgentEvent>();
    var turn =
        CompletableFuture.runAsync(() ->
            server.run(
                root,
                "s1",
                Outgoing.of("stall please"),
                Session.Mode.ASK,
                "",
                "low",
                c -> false,
                events::add));
    for (int i = 0; i < 100 && events.stream().noneMatch(e -> e instanceof AgentEvent.Text); i++) {
      Thread.sleep(50);
    }
    long t0 = System.nanoTime();
    server.stop("s1");
    turn.get(2, TimeUnit.SECONDS);
    assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(1000);
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));

    var restarted = new ArrayList<AgentEvent>();
    server.run(
        root,
        "s1",
        Outgoing.of("stall again"),
        Session.Mode.ASK,
        "",
        "low",
        call -> false,
        event -> {
          restarted.add(event);
          if (event instanceof AgentEvent.Text) {
            server.stop("s1");
          }
        });
    assertThat(restarted.getLast()).isEqualTo(new AgentEvent.Finished("", true));

    var next = run("say hello");
    assertThat(next.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(next).anyMatch(e -> e instanceof AgentEvent.Text t && t.delta().equals("hello"));
  }

  @Test
  void stopDropsQueuedStreamEventsAndEndsTheTurnAsStopped() throws IOException {
    var events = new ArrayList<AgentEvent>();
    server.run(
        root,
        "s1",
        Outgoing.of(
            """
            script [{"text":"first"},{"tool":"c0","ok":true},{"text":"queued"},{"hang":true}]\
            """),
        Session.Mode.AUTO,
        "",
        "low",
        call -> false,
        event -> {
          if (!(event
              instanceof AgentEvent.Backend)) { // Codex naming its thread: not the transcript
            events.add(event);
          }
          if (event instanceof AgentEvent.ToolCall) {
            server.stop("s1");
          }
        });
    assertThat(events).hasSize(4);
    assertThat(events.getFirst()).isEqualTo(new AgentEvent.Text("m0", "first"));
    assertThat(events.get(1)).isInstanceOf(AgentEvent.ToolCall.class);
    assertThat(events.get(2))
        .isEqualTo(new AgentEvent.ToolResult("c0", "Stopped", AgentEvent.Outcome.DENIED));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
    assertThat(run("say hello").getLast()).isEqualTo(new AgentEvent.Finished("", false));
  }

  @Test
  void stopWhileTheTurnIsBeingStartedEndsIt() throws Exception {
    var events = new ArrayList<AgentEvent>();
    var turn =
        CompletableFuture.runAsync(() ->
            server.run(
                root,
                "s1",
                Outgoing.of("hang forever"),
                Session.Mode.ASK,
                "",
                "low",
                c -> false,
                e -> {
                  if (!(e instanceof AgentEvent.Backend)) {
                    events.add(e);
                  }
                }));
    for (int i = 0; i < 100 && !Files.exists(dir.resolve("fake.log")); i++) {
      Thread.sleep(50);
    }
    Thread.sleep(300); // turn/start is out and unanswered
    server.stop("s1");
    turn.get(2, TimeUnit.SECONDS);
    assertThat(events).containsExactly(new AgentEvent.Finished("", true));
  }

  @Test
  void aBackendThatNeverAnswersARequestIsGivenUpOn() {
    var impatient =
        new CodexServer(
            new Codex(dir.resolve("codex")),
            Duration.ofSeconds(30),
            Patience.DEFAULT,
            Duration.ofMillis(800),
            Duration.ofMillis(400));
    try {
      var events = new ArrayList<AgentEvent>();
      impatient.run(
          root,
          "s1",
          Outgoing.of("hang forever"),
          Session.Mode.ASK,
          "",
          "low",
          c -> false,
          e -> {
            if (!(e instanceof AgentEvent.Backend)) {
              events.add(e);
            }
          });
      assertThat(events).hasSize(1);
      assertThat(error(events)).isEqualTo("Codex: Codex did not answer turn/start within 1 s");
    } finally {
      impatient.close();
    }
  }

  @Test
  void messagesThatCannotBeReadAreSkippedAndTheTurnGoesOn() {
    var events = run("noise then hello");
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(events).anyMatch(e -> e instanceof AgentEvent.Text t && t.delta().equals("hello"));
  }

  @Test
  void anAppServerThatDiesAtStartIsReportedWithItsReason() throws IOException {
    var broken = dir.resolve("broken");
    Files.writeString(broken, "#!/bin/sh\necho 'codex: bad config' >&2\nexit 2\n");
    Files.setPosixFilePermissions(broken, PosixFilePermissions.fromString("rwx------"));
    var dead =
        new CodexServer(
            new Codex(broken),
            Duration.ofSeconds(30),
            Patience.DEFAULT,
            Duration.ofSeconds(5),
            Duration.ofMillis(400));
    try {
      var events = new ArrayList<AgentEvent>();
      dead.run(root, "s1", Outgoing.of("hi"), Session.Mode.ASK, "", "low", c -> false, events::add);
      assertThat(error(events))
          .startsWith("Codex: Codex's app server stopped unexpectedly")
          .contains("exit 2")
          .contains("bad config");
    } finally {
      dead.close();
    }
  }

  /**
   * An app server that answers {@code initialize}, closes its input and then ends: the write of
   * {@code initialized} fails while the process is still alive, and the notice still names why it
   * ended, not the broken pipe.
   */
  @Test
  void anAppServerThatClosesItsInputAsItDiesIsReportedWithItsReason() throws IOException {
    var broken = dir.resolve("closing");
    Files.writeString(
        broken,
        """
        #!/bin/sh
        read line
        exec 0<&-
        id=$(printf '%s' "$line" | sed 's/.*"id":\\([0-9]*\\).*/\\1/')
        printf '{"id":%s,"result":{}}\\n' "$id"
        sleep 0.3
        echo 'codex: bad config' >&2
        exit 2
        """);
    Files.setPosixFilePermissions(broken, PosixFilePermissions.fromString("rwx------"));
    var dead =
        new CodexServer(
            new Codex(broken),
            Duration.ofSeconds(30),
            Patience.DEFAULT,
            Duration.ofSeconds(5),
            Duration.ofMillis(400));
    try {
      var events = new ArrayList<AgentEvent>();
      dead.run(root, "s1", Outgoing.of("hi"), Session.Mode.ASK, "", "low", c -> false, events::add);
      assertThat(error(events))
          .startsWith("Codex: Codex's app server stopped unexpectedly")
          .contains("exit 2")
          .contains("bad config")
          .doesNotContainIgnoringCase("broken pipe");
    } finally {
      dead.close();
    }
  }

  @Test
  void stopReachesATurnWhileTheAppServerIsStillStarting() throws Exception {
    var slow = dir.resolve("slow");
    Files.writeString(slow, "#!/bin/sh\nexec sleep 30\n");
    Files.setPosixFilePermissions(slow, PosixFilePermissions.fromString("rwx------"));
    var starting =
        new CodexServer(
            new Codex(slow),
            Duration.ofSeconds(30),
            Patience.DEFAULT,
            Duration.ofSeconds(20),
            Duration.ofMillis(400));
    try {
      var events = new ArrayList<AgentEvent>();
      var turn =
          CompletableFuture.runAsync(() ->
              starting.run(
                  root,
                  "s1",
                  Outgoing.of("hi"),
                  Session.Mode.ASK,
                  "",
                  "low",
                  c -> false,
                  events::add));
      Thread.sleep(400);
      starting.stop("s1");
      turn.get(2, TimeUnit.SECONDS);
      assertThat(events).containsExactly(new AgentEvent.Finished("", true));
    } finally {
      starting.close();
    }
  }

  @Test
  void anAppServerThatCannotStartLeavesTheRequestToCodexExecWithoutAWord() throws IOException {
    var broken = dir.resolve("broken");
    Files.writeString(broken, "#!/bin/sh\nexit 2\n");
    Files.setPosixFilePermissions(broken, PosixFilePermissions.fromString("rwx------"));
    var dead = new CodexServer(new Codex(broken));
    try {
      var events = new ArrayList<AgentEvent>();
      assertThat(
              dead.runIfAvailable(
                  root,
                  "s1",
                  Outgoing.of("hi"),
                  Session.Mode.ASK,
                  "",
                  "low",
                  c -> false,
                  events::add))
          .isFalse();
      assertThat(events).isEmpty();
    } finally {
      dead.close();
    }
  }
}
