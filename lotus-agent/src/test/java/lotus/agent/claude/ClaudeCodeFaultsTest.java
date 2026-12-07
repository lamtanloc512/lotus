package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import lotus.agent.AgentEvent;
import lotus.agent.Outgoing;
import lotus.agent.Patience;
import lotus.agent.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Claude Code's process going wrong: dying, going silent, being stopped. Scripted by the stand-in
 * {@code claude}.
 */
class ClaudeCodeFaultsTest {

  Path dir;
  Path root;
  Path log;
  ClaudeCode claude;

  @BeforeEach
  void fake() throws IOException {
    dir = Files.createTempDirectory("claude-faults");
    root = Files.createDirectory(dir.resolve("project"));
    log = dir.resolve("argv.log");
    claude =
        new ClaudeCode(
            ClaudeCodeTest.fake(dir, log),
            List.of(),
            new Patience(Duration.ofMillis(50), Duration.ofMillis(200), Duration.ofMillis(1200)));
  }

  @AfterEach
  void clean() throws IOException {
    claude.close();
    try (var files = Files.walk(dir)) {
      for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(f);
      }
    }
  }

  private List<AgentEvent> run(String request) {
    var events = new ArrayList<AgentEvent>();
    claude.run(
        root,
        "s1",
        Outgoing.of(request),
        Session.Mode.ASK,
        "sonnet",
        "low",
        c -> false,
        events::add);
    return events;
  }

  @Test
  void aSilentProcessIsShownAsWaitingThenGivenUpAndTheNextRequestResumes() throws IOException {
    run("hello");
    var events = run("stall please");
    assertThat(events)
        .anyMatch(e ->
            e instanceof AgentEvent.Status s && s.text().startsWith("Waiting for Claude Code… "));
    var last = (AgentEvent.Finished) events.getLast();
    assertThat(last.stopped()).isFalse();
    assertThat(last.error())
        .startsWith("Claude Code said nothing for")
        .endsWith("Send your request again to carry on.");

    var next = run("hello");
    assertThat(next.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(Files.readAllLines(log)).hasSize(2);
    assertThat(Files.readAllLines(log).get(1)).contains("--resume");
  }

  @Test
  void stopEndsAStalledTurnAtOnceAndTheNextRequestWorks() throws Exception {
    var slow = new ClaudeCode(dir.resolve("claude"), List.of(), Patience.DEFAULT);
    var events = new ArrayList<AgentEvent>();
    var turn =
        CompletableFuture.runAsync(() ->
            slow.run(
                root,
                "s1",
                Outgoing.of("stall please"),
                Session.Mode.ASK,
                "sonnet",
                "low",
                c -> false,
                events::add));
    for (int i = 0; i < 200 && events.stream().noneMatch(e -> e instanceof AgentEvent.Text); i++) {
      Thread.sleep(50);
    }
    long t0 = System.nanoTime();
    slow.stop("s1");
    turn.get(2, TimeUnit.SECONDS);
    assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(1000);
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", true));
    var next = new ArrayList<AgentEvent>();
    slow.run(
        root, "s1", Outgoing.of("hello"), Session.Mode.ASK, "sonnet", "low", c -> false, next::add);
    assertThat(next.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    slow.close();
  }

  @Test
  void aTurnThatSpeaksInTimeShowsNoWaitingStatus() {
    var patient = new ClaudeCode(dir.resolve("claude"), List.of(), Patience.DEFAULT);
    try {
      var events = new ArrayList<AgentEvent>();
      patient.run(
          root,
          "s2",
          Outgoing.of("hello"),
          Session.Mode.ASK,
          "sonnet",
          "low",
          c -> false,
          events::add);
      assertThat(events).noneMatch(e -> e instanceof AgentEvent.Status);
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    } finally {
      patient.close();
    }
  }
}
