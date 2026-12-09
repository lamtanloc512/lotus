package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.Outgoing;
import lotus.agent.Session;
import org.junit.jupiter.api.Test;

/**
 * One tiny request to the real Claude Code, signed in as the user is: opt-in ({@code
 * -Dlotus.realClaude=true}), since it spends the account's quota. The lines Claude Code wrote are
 * kept in {@code target/claude-real.jsonl}. With {@code -Dlotus.claudeBaseUrl=http://...} Claude
 * Code talks to that address instead of Anthropic's (a stand-in model server), with a dummy key.
 */
class ClaudeCodeRealTest {

  @Test
  void aTinyRequestEndsInAReplyOrAnError() throws IOException {
    assumeTrue(Boolean.getBoolean("lotus.realClaude"), "set -Dlotus.realClaude=true to run");
    var home = Path.of(System.getProperty("user.home"));
    var found =
        ClaudeCode.find(
            List.of(
                home.resolve(".local/bin"),
                Path.of("/opt/homebrew/bin"),
                Path.of("/usr/local/bin")));
    assumeTrue(found.isPresent(), "claude is not installed");
    var dir = Files.createTempDirectory("claude-real");
    var lines = Path.of("target/claude-real.jsonl").toAbsolutePath();
    var tee = dir.resolve("claude");
    Files.writeString(
        tee, "#!/bin/sh\n" + base() + "\"" + found.get() + "\" \"$@\" | tee \"" + lines + "\"\n");
    Files.setPosixFilePermissions(tee, PosixFilePermissions.fromString("rwx------"));
    var root = Files.createDirectory(dir.resolve("project"));
    try (var claude = new ClaudeCode(tee, List.of(found.get().getParent()))) {
      var events = new ArrayList<AgentEvent>();
      claude.run(
          root,
          "real",
          Outgoing.of("Reply with the single word: hi"),
          Session.Mode.PLAN,
          "haiku",
          "low",
          c -> false,
          events::add);
      events.forEach(e -> System.out.println("[claude-real] " + e));
      var end = (AgentEvent.Finished) events.getLast();
      assertThat(end.stopped()).isFalse();
      if (end.error().isEmpty()) {
        assertThat(events).anyMatch(e -> e instanceof AgentEvent.Text t && !t.delta().isBlank());
      } else {
        assertThat(events).noneMatch(e -> e instanceof AgentEvent.Text);
      }
    } finally {
      try (var files = Files.walk(dir)) {
        for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
          Files.deleteIfExists(f);
        }
      }
    }
  }

  @Test
  void theWindowIsCountedByClaudeCodeBeforeAndAfterATurn() throws IOException {
    assumeTrue(Boolean.getBoolean("lotus.realClaude"), "set -Dlotus.realClaude=true to run");
    var home = Path.of(System.getProperty("user.home"));
    var found =
        ClaudeCode.find(
            List.of(
                home.resolve(".local/bin"),
                Path.of("/opt/homebrew/bin"),
                Path.of("/usr/local/bin")));
    assumeTrue(found.isPresent(), "claude is not installed");
    var root = Files.createTempDirectory("claude-context");
    Files.writeString(root.resolve("CLAUDE.md"), "Answer in one word.\n");
    try (var claude = new ClaudeCode(found.get(), List.of(found.get().getParent()))) {
      var file = root.toRealPath().resolve("CLAUDE.md").toString();
      var before = claude.context(root, "fresh");
      System.out.println("[claude-context] before " + before);
      assertThat(before.parts()).anyMatch(p -> p.exact() && p.kind() == Context.Kind.SYSTEM);
      assertThat(before.parts()).noneMatch(p -> p.kind() == Context.Kind.CONVERSATION);
      assertThat(before.parts()).anyMatch(p -> p.exact() && p.source().equals(file));
      claude.run(
          root,
          "real",
          Outgoing.of("Reply with the single word: hi"),
          Session.Mode.PLAN,
          "haiku",
          "low",
          c -> false,
          e -> {});
      var after = claude.context(root, "real");
      System.out.println("[claude-context] after " + after);
      assertThat(after.counted()).isPositive();
      assertThat(after.size()).isEqualTo(after.counted());
      assertThat(after.parts())
          .anyMatch(p -> p.exact() && p.kind() == Context.Kind.CONVERSATION && p.tokens() > 0);
    } finally {
      try (var files = Files.walk(root)) {
        for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
          Files.deleteIfExists(f);
        }
      }
    }
  }

  /**
   * The environment a stand-in model server needs, as shell assignments; nothing when Anthropic's
   * is used.
   */
  private static String base() {
    var url = System.getProperty("lotus.claudeBaseUrl", "");
    return url.isEmpty()
        ? ""
        : "export ANTHROPIC_BASE_URL='" + url + "' ANTHROPIC_API_KEY=sk-ant-stand-in\n";
  }

  /**
   * A steer written while the real Claude Code runs the first of three {@code sleep 3} commands
   * reaches the model at its next step: Claude Code says it took it in ({@link AgentEvent.Steered})
   * before the turn ends, and the answer carries the code word it asked for.
   */
  @Test
  void aSteerReachesTheModelMidTurn() throws Exception {
    assumeTrue(Boolean.getBoolean("lotus.realClaude"), "set -Dlotus.realClaude=true to run");
    var home = Path.of(System.getProperty("user.home"));
    var found =
        ClaudeCode.find(
            List.of(
                home.resolve(".local/bin"),
                Path.of("/opt/homebrew/bin"),
                Path.of("/usr/local/bin")));
    assumeTrue(found.isPresent(), "claude is not installed");
    var dir = Files.createTempDirectory("claude-real");
    var lines = Path.of("target/claude-real-steer.jsonl").toAbsolutePath();
    var tee = dir.resolve("claude");
    Files.writeString(
        tee, "#!/bin/sh\n" + base() + "\"" + found.get() + "\" \"$@\" | tee \"" + lines + "\"\n");
    Files.setPosixFilePermissions(tee, PosixFilePermissions.fromString("rwx------"));
    var root = Files.createDirectory(dir.resolve("project"));
    try (var claude = new ClaudeCode(tee, List.of(found.get().getParent()))) {
      var events = new CopyOnWriteArrayList<AgentEvent>();
      var t =
          Thread.ofVirtual()
              .start(() ->
                  claude.run(
                      root,
                      "real",
                      Outgoing.of(
                          "Use the Bash tool to run the command `sleep 3` three times, as three"
                              + " separate tool calls, one after the other. Then reply with one"
                              + " short sentence."),
                      Session.Mode.ASK,
                      "haiku",
                      "low",
                      c -> true,
                      events::add));
      long deadline = System.nanoTime() + 120_000_000_000L;
      while (events.stream().noneMatch(e -> e instanceof AgentEvent.ToolCall)
          && t.isAlive()
          && System.nanoTime() < deadline) {
        Thread.sleep(20);
      }
      assertThat(
              claude.steer(
                  "real", "steer-1", "In your final sentence, say the code word PERIWINKLE."))
          .isTrue();
      t.join(180_000);
      events.forEach(e -> System.out.println("[claude-real] " + e));
      int steered = events.indexOf(new AgentEvent.Steered("steer-1"));
      int calls = (int) events.stream().filter(e -> e instanceof AgentEvent.ToolCall).count();
      assertThat(steered).isPositive();
      assertThat(events.subList(steered, events.size()))
          .anyMatch(e -> e instanceof AgentEvent.ToolCall);
      assertThat(calls).isGreaterThanOrEqualTo(2);
      assertThat(events)
          .anyMatch(e -> e instanceof AgentEvent.Text x && x.delta().contains("PERIWINKLE"));
      assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    } finally {
      try (var files = Files.walk(dir)) {
        for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
          Files.deleteIfExists(f);
        }
      }
    }
  }
}
