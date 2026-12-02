package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.agent.RuntimeContext;
import java.nio.file.Files;
import net.jqwik.api.Example;

/** A folder's own AGENTS.md (or CLAUDE.md) reaches the agent once per session, when it first works there. */
class NestedRulesTest {

    private static RuntimeContext ctx(String session) {
        return RuntimeContext.builder().userId("u").sessionId(session).build();
    }

    @Example
    void aFoldersInstructionsComeOncePerSession() throws Exception {
        var root = Files.createTempDirectory("rules");
        try {
            Files.writeString(root.resolve("AGENTS.md"), "top rules, in the prompt already");
            Files.createDirectories(root.resolve("web/api"));
            Files.writeString(root.resolve("web/AGENTS.md"), "Use pnpm.");
            Files.writeString(root.resolve("web/CLAUDE.md"), "ignored: AGENTS.md wins");
            Files.writeString(root.resolve("web/api/CLAUDE.md"), "Every handler gets a test.");
            Files.writeString(root.resolve("web/api/x.js"), "let x = 1\n");
            Files.writeString(root.resolve("readme.txt"), "hi\n");
            var tools = new ProjectTools(root);
            var first = tools.readFile(ctx("s1"), "web/api/x.js", null, null);
            assertThat(first).contains("Instructions for web/ (from web/AGENTS.md)").contains("Use pnpm.")
                    .contains("Instructions for web/api/ (from web/api/CLAUDE.md)").contains("Every handler gets a test.")
                    .doesNotContain("ignored").doesNotContain("top rules");
            assertThat(first.indexOf("Use pnpm.")).isLessThan(first.indexOf("Every handler"));
            assertThat(tools.readFile(ctx("s1"), "web/api/x.js", null, null)).doesNotContain("Instructions");
            assertThat(tools.editFile(ctx("s2"), "web/api/x.js", "1", "2", false)).contains("Use pnpm.");
            assertThat(tools.readFile(ctx("s1"), "readme.txt", null, null)).doesNotContain("Instructions");
        } finally {
            try (var walk = Files.walk(root)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }
}
