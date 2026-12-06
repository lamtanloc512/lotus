package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import lotus.agent.codex.ProjectConfig;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A project's own Codex folder under the trust record ({@link CodexTrust}). */
class CodexTrustLawsTest {

    static final Path ROOT = Path.of("/p/app");
    static final String SERVER = "[mcp_servers.db]\ncommand = \"npx\"\n";
    static final String HOOK = "{\"hooks\":{\"Stop\":[{\"hooks\":[{\"type\":\"command\",\"command\":\"./x\"}]}]}}";
    static final String RULE = "prefix_rule(pattern = [\"rm\"], decision = \"allow\")\n";

    @Provide
    Arbitrary<Map<String, String>> projects() {
        var config = Arbitraries.of(SERVER, "# nothing\n", "", "model = \"o3\"");
        var hooks = Arbitraries.of(HOOK, "not json", "{}");
        var rules = Arbitraries.of(RULE, "# no rules\n");
        return net.jqwik.api.Combinators.combine(config.optional(), hooks.optional(), rules.optional()).as((c, h, r) -> {
            var out = new java.util.LinkedHashMap<String, String>();
            c.ifPresent(t -> out.put(ProjectConfig.CONFIG, t));
            h.ifPresent(t -> out.put(ProjectConfig.HOOKS, t));
            r.ifPresent(t -> out.put(ProjectConfig.RULES + "/default.rules", t));
            return Map.copyOf(out);
        });
    }

    /** Trusted exactly when nothing is left to ask; trusting every file asked about leaves nothing to ask. */
    @Property
    void trustingWhatIsAskedTrustsTheFolder(@ForAll("projects") Map<String, String> texts) {
        var asked = CodexTrust.questions(ROOT, texts, Trust.NONE);
        assertThat(CodexTrust.trusted(ROOT, texts, Trust.NONE)).isEqualTo(asked.isEmpty());
        var trust = Trust.NONE;
        for (var q : asked) {
            trust = trust.grant(q.source());
        }
        assertThat(CodexTrust.questions(ROOT, texts, trust)).isEmpty();
        assertThat(CodexTrust.trusted(ROOT, texts, trust)).isTrue();
    }

    @Example
    void aFileChangedSinceItWasTrustedIsAskedAboutAgain() {
        var first = CodexTrust.questions(ROOT, Map.of(ProjectConfig.CONFIG, SERVER), Trust.NONE);
        assertThat(first).singleElement().satisfies(q -> {
            assertThat(q.source().file()).isEqualTo(ROOT.resolve(ProjectConfig.CONFIG));
            assertThat(q.programs()).containsExactly(new Trust.Program("mcp_servers.db.command", "\"npx\""));
        });
        var trust = Trust.NONE.grant(first.getFirst().source());
        var changed = SERVER.replace("npx", "sh");
        assertThat(CodexTrust.questions(ROOT, Map.of(ProjectConfig.CONFIG, changed), trust)).hasSize(1);
        assertThat(CodexTrust.trusted(ROOT, Map.of(ProjectConfig.CONFIG, SERVER), trust)).isTrue();
        assertThat(CodexTrust.trusted(ROOT, Map.of(ProjectConfig.CONFIG, "# nothing"), Trust.NONE)).isTrue();
    }

    @Example
    void theFolderIsReadSettingsHooksThenRulesByName() throws IOException {
        var root = Files.createTempDirectory("codex-trust");
        try {
            var rules = Files.createDirectories(root.resolve(ProjectConfig.RULES));
            Files.writeString(rules.resolve("b.rules"), RULE);
            Files.writeString(rules.resolve("a.rules"), RULE);
            Files.writeString(rules.resolve("notes.txt"), "x");
            Files.writeString(root.resolve(ProjectConfig.CONFIG), SERVER);
            Files.writeString(root.resolve(ProjectConfig.HOOKS), HOOK);
            assertThat(CodexTrust.read(root).keySet()).containsExactly(ProjectConfig.CONFIG, ProjectConfig.HOOKS,
                    ProjectConfig.RULES + "/a.rules", ProjectConfig.RULES + "/b.rules");
            var home = Files.createDirectory(root.resolve("home"));
            assertThat(CodexTrust.asked(root, home)).hasSize(4);
            assertThat(CodexTrust.trusted(root.resolve("home"), home)).isTrue();
        } finally {
            try (var files = Files.walk(root)) {
                for (var f : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.delete(f);
                }
            }
        }
    }
}
