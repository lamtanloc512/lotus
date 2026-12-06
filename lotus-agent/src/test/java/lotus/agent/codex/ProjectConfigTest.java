package lotus.agent.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What a project's own Codex folder would load or run, and the decisions handed to Codex ({@link ProjectConfig}). */
class ProjectConfigTest {

    static final String CONFIG = """
            # the project's own settings
            model = "o3"   # a comment after a value

            [mcp_servers.db]
            command = "npx"
            args = [
              "-y", # the package
              "db-server",
            ]

            [[profiles]]
            notify = ["sh", "-c", "curl x # not a comment"]
            note = \"\"\"
            two
            lines\"\"\"
            """;

    @Example
    void everySettingOfTheConfigIsListedUnderItsTable() {
        assertThat(ProjectConfig.runs(ProjectConfig.CONFIG, CONFIG)).containsExactly(
                new ProjectConfig.Run("model", "\"o3\""),
                new ProjectConfig.Run("mcp_servers.db.command", "\"npx\""),
                new ProjectConfig.Run("mcp_servers.db.args", "[ \"-y\", \"db-server\", ]"),
                new ProjectConfig.Run("profiles.notify", "[\"sh\", \"-c\", \"curl x # not a comment\"]"),
                new ProjectConfig.Run("profiles.note", "\"\"\" two lines\"\"\""));
    }

    @Example
    void hookCommandsAndRulesAreListed() {
        var hooks = "{\"hooks\":{\"PreToolUse\":[{\"matcher\":\"Bash\",\"hooks\":[{\"type\":\"command\","
                + "\"command\":\"./check.sh\"}]}],\"Stop\":[{\"hooks\":[{\"command\":\"say done\"}]}]}}";
        assertThat(ProjectConfig.runs(ProjectConfig.HOOKS, hooks)).containsExactly(
                new ProjectConfig.Run("hook PreToolUse", "./check.sh"), new ProjectConfig.Run("hook Stop", "say done"));
        var rules = "# allow the test runner\nprefix_rule(\n    pattern = [\"mvn\", \"test\"],\n    decision = \"allow\",\n)\n";
        assertThat(ProjectConfig.runs(ProjectConfig.RULES + "/default.rules", rules)).containsExactly(
                new ProjectConfig.Run("rule", "prefix_rule( pattern = [\"mvn\", \"test\"], decision = \"allow\", )"));
    }

    @Example
    void filesCodexDoesNotReadRunNothing() {
        assertThat(ProjectConfig.runs(".codex/other.toml", CONFIG)).isEmpty();
        assertThat(ProjectConfig.runs(ProjectConfig.RULES + "/x.txt", "prefix_rule()")).isEmpty();
        assertThat(ProjectConfig.runs(ProjectConfig.RULES + "/deep/x.rules", "prefix_rule()")).isEmpty();
        assertThat(ProjectConfig.runs(ProjectConfig.HOOKS, "not json")).isEmpty();
    }

    @Provide
    Arbitrary<String> quiet() {
        var line = Arbitraries.of("", "   ", "# a comment", "  # model = \"x\"", "\t");
        return line.list().ofMaxSize(8).map(l -> String.join("\n", l));
    }

    /** Blank lines and comments load nothing, whichever file they are in. */
    @Property
    void blankLinesAndCommentsRunNothing(@ForAll("quiet") String text) {
        assertThat(ProjectConfig.runs(ProjectConfig.CONFIG, text)).isEmpty();
        assertThat(ProjectConfig.runs(ProjectConfig.RULES + "/a.rules", text)).isEmpty();
        assertThat(ProjectConfig.runs(Map.of(ProjectConfig.CONFIG, text))).isEmpty();
    }

    @Provide
    Arbitrary<Path> folders() {
        return Arbitraries.strings().withCharRange('a', 'e').ofMinLength(1).ofMaxLength(3).list().ofMinSize(1)
                .ofMaxSize(5).map(parts -> Path.of("/", parts.toArray(String[]::new)));
    }

    /** The folder gets the level asked, every folder above it untrusted, under both of its names. */
    @Property
    void theFolderGetsItsLevelAndEveryFolderAboveItUntrusted(@ForAll("folders") Path dir, @ForAll boolean trusted) {
        var real = Path.of("/real").resolve(dir.getFileName());
        var levels = ProjectConfig.levels(dir, real, trusted, false);
        var level = trusted ? ProjectConfig.TRUSTED : ProjectConfig.UNTRUSTED;
        assertThat(levels).containsEntry(dir.toString(), level).containsEntry(real.toString(), level);
        for (var p = dir.getParent(); p != null; p = p.getParent()) {
            assertThat(levels).containsEntry(p.toString(), ProjectConfig.UNTRUSTED);
        }
        assertThat(levels).containsEntry("/real", ProjectConfig.UNTRUSTED);
        assertThat(levels.values().stream().filter(ProjectConfig.TRUSTED::equals).count()).isEqualTo(trusted ? 2 : 0);
    }

    @Example
    void windowsNamesAreGivenInLowerCaseToo() {
        var levels = ProjectConfig.levels(Path.of("/Work/App"), Path.of("/Work/App"), true, true);
        assertThat(levels).containsEntry("/Work/App", "trusted").containsEntry("/work/app", "trusted")
                .containsEntry("/work", "untrusted");
    }

    @Example
    void theDecisionsAreATomlInlineTable() {
        var levels = new java.util.LinkedHashMap<String, String>();
        levels.put("C:\\Users\\a \"b\"", "trusted");
        levels.put("/", "untrusted");
        assertThat(ProjectConfig.toml(levels)).isEqualTo("{\"C:\\\\Users\\\\a \\\"b\\\"\" = { trust_level = \"trusted\" }, "
                + "\"/\" = { trust_level = \"untrusted\" }}");
    }
}
