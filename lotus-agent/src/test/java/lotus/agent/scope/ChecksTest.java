package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Every edit's result carries what the language server says of the file; the diagnostics tool asks it. */
class ChecksTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("checks");
        Files.writeString(root.resolve("a.py"), "x = 1\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    @Example
    void editsCarryTheServersProblems() throws Exception {
        var tools = new ProjectTools(root);
        var launched = new java.util.ArrayList<Boolean>();
        tools.checks((file, text, launch) -> {
            launched.add(launch);
            return file.getFileName().toString().endsWith(".py") ? Optional.of(text.contains("bad")
                    ? List.of("2:5 error: bad is not defined (pyright)") : List.of()) : Optional.empty();
        });
        var ctx = io.agentscope.core.agent.RuntimeContext.builder().userId("u").sessionId("s").build();
        assertThat(tools.editFile(ctx, "a.py", "x = 1", "x = 1\ny = bad", false))
                .contains("The language server reports:\n2:5 error: bad is not defined (pyright)");
        assertThat(tools.writeFile(ctx, "b.py", "ok = 1\n")).isEqualTo("Created b.py");
        assertThat(tools.writeFile(ctx, "c.txt", "bad\n")).isEqualTo("Created c.txt");
        assertThat(launched).containsOnly(false); // an edit never starts a server
        assertThat(tools.diagnostics("a.py")).isEqualTo("2:5 error: bad is not defined (pyright)");
        assertThat(tools.diagnostics("b.py")).isEqualTo("No problems reported for b.py.");
        assertThat(tools.diagnostics("c.txt")).isEqualTo("No language server checks c.txt.");
        assertThat(launched.getLast()).isTrue();
    }
}
