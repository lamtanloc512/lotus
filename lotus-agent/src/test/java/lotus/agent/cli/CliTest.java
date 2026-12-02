package lotus.agent.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import lotus.agent.Replay;
import net.jqwik.api.Example;

/** The agent from a terminal: the conversation printed or as JSON, approvals refused unless allowed, sessions kept. */
class CliTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(ScriptedEngine engine, String... args) throws Exception {
        return Cli.run(List.of(args), new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), root -> engine);
    }

    @Example
    void aRunPrintsTheConversationAndRefusesWhatItWouldAsk() throws Exception {
        var engine = new ScriptedEngine();
        assertThat(run(engine, "--mode", "ask", "Say", "new")).isZero();
        assertThat(engine.requests).containsExactly("Say new");
        assertThat(engine.answers).containsExactly(Map.of("c1", false));
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("Hello.").contains("▸ edit_file a.txt")
                .contains("[~] Edit a.txt").contains("denied: The user said no.");
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("--yes allows it");
        assertThat(engine.closed).isTrue();
    }

    @Example
    void yesAllowsAndJsonPrintsLines() throws Exception {
        var engine = new ScriptedEngine();
        assertThat(run(engine, "--yes", "--json", "go")).isZero();
        assertThat(engine.answers).containsExactly(Map.of("c1", true));
        var lines = out.toString(StandardCharsets.UTF_8).lines().toList();
        assertThat(lines).first().isEqualTo("{\"type\":\"text\",\"block\":\"b1\",\"text\":\"Hello.\"}");
        assertThat(lines).anyMatch(l -> l.contains("\"type\":\"file_changed\"") && l.contains("\"after\":\"new\\n\""));
        assertThat(lines.getLast()).isEqualTo("{\"type\":\"finished\",\"error\":\"\",\"stopped\":false}");
    }

    /** A session file keeps the turn, and the next run gives the model the conversation again. */
    @Example
    void aSessionFileContinues() throws Exception {
        var file = Files.createTempFile("session", ".lotus");
        Files.delete(file);
        try {
            var first = new ScriptedEngine();
            run(first, "--yes", "--session", file.toString(), "First");
            assertThat(Files.readString(file)).contains("item\tuser\tFirst");
            var second = new ScriptedEngine();
            run(second, "--yes", "--session", file.toString(), "Second");
            assertThat(second.requests.getFirst()).startsWith(Replay.HEAD.substring(0, 20)).contains("User: First")
                    .endsWith("Second");
            assertThat(Files.readString(file)).contains("item\tuser\tSecond");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Example
    void wrongArgumentsSayHow() throws Exception {
        assertThat(run(new ScriptedEngine())).isEqualTo(2);
        assertThat(run(new ScriptedEngine(), "--mode", "wild", "x")).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("unknown mode wild").contains("usage:");
    }
}
