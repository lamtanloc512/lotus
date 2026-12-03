package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import org.junit.jupiter.api.Test;

/**
 * One tiny request to the real Claude Code, signed in as the user is: opt-in ({@code -Dlotus.realClaude=true}),
 * since it spends the account's quota. The lines Claude Code wrote are kept in {@code target/claude-real.jsonl}.
 */
class ClaudeCodeRealTest {

    @Test
    void aTinyRequestEndsInAReplyOrAnError() throws IOException {
        assumeTrue(Boolean.getBoolean("lotus.realClaude"), "set -Dlotus.realClaude=true to run");
        var home = Path.of(System.getProperty("user.home"));
        var found = ClaudeCode.find(List.of(home.resolve(".local/bin"), Path.of("/opt/homebrew/bin"),
                Path.of("/usr/local/bin")));
        assumeTrue(found.isPresent(), "claude is not installed");
        var dir = Files.createTempDirectory("claude-real");
        var lines = Path.of("target/claude-real.jsonl").toAbsolutePath();
        var tee = dir.resolve("claude");
        Files.writeString(tee, "#!/bin/sh\n\"" + found.get() + "\" \"$@\" | tee \"" + lines + "\"\n");
        Files.setPosixFilePermissions(tee, PosixFilePermissions.fromString("rwx------"));
        var root = Files.createDirectory(dir.resolve("project"));
        try (var claude = new ClaudeCode(tee, List.of(found.get().getParent()))) {
            var events = new ArrayList<AgentEvent>();
            claude.run(root, "real", "Reply with the single word: hi", Session.Mode.PLAN, "haiku", "low", c -> false,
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
                for (var f : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(f);
                }
            }
        }
    }
}
