package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.PluginStore;
import lotus.agent.scope.AgentSettings;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The right-hand panel's Customize section, headless: it lists the plugins, MCP servers, skills, commands and
 * subagents with whose each is; a plugin's switch turns it off and rebuilds the agent; a row opens its file.
 */
class CustomizeTest {

    private Path dir;
    private Path settings;
    private Path root;
    private PluginStore store;
    private final AtomicInteger reloads = new AtomicInteger();
    private AgentSetup.Connections connections = AgentSetup.Connections.NONE;

    @BeforeEach
    void setUp() throws IOException {
        dir = Files.createTempDirectory("customize").toRealPath();
        settings = Files.createDirectories(dir.resolve("home/.lotuspad"));
        root = Files.createDirectories(dir.resolve("project"));
        store = new PluginStore(settings.resolve("plugins"), (u, r, s, i) -> {
            throw new IOException("no git here");
        }, dir.resolve("home"));
        var acme = dir.resolve("acme");
        write(acme.resolve(lotus.agent.Plugins.MANIFEST), """
                {"name": "acme", "version": "1.0.0", "description": "Acme tools", "hooks": "./hooks.json"}""");
        write(acme.resolve("skills/check/SKILL.md"), "---\ndescription: Check a change\n---\nCheck it.\n");
        write(acme.resolve("commands/fix.md"), "Fix it\n");
        write(acme.resolve(".mcp.json"), "{\"mcpServers\": {\"db\": {\"command\": \"node\"}}}");
        store.installFolder(acme);
        write(settings.resolve("skills/notes/SKILL.md"), "Take notes.\n");
        write(settings.resolve("mcp.json"), "{\"mcpServers\": {\"docs\": {\"type\": \"http\", \"url\": \"https://x.dev/mcp\"}}}");
        write(root.resolve(".claude/agents/reviewer.md"), "---\ndescription: Reviews\n---\nReview.\n");
    }

    @AfterEach
    void tearDown() throws IOException {
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private final class Port extends AgentPanelTest.Quiet {
        @Override
        public AgentSetup setup(Path folder) {
            return AgentSetup.read(settings, folder, store, connections);
        }

        @Override
        public Optional<PluginStore> plugins() {
            return Optional.of(store);
        }

        @Override
        public void reload() {
            reloads.incrementAndGet();
        }
    }

    private Headless<Pad.Model, Pad.Msg> start() {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new Port(), p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, LanguagePort.NONE, SessionStore.NONE, lotus.git.GitPort.NONE);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1500, 1000), TextMeasurer.monospace(), Platform.MAC).settle().send(new Harness.ShowRight()).settle();
    }

    @Test
    void theSectionListsEachPartWithWhoseItIs() {
        var app = start();
        var dump = app.dump();
        assertThat(dump).contains("text \"Customize\"").contains("text \"1 plugin · 2 MCP · 2 skills · 1 command\"");
        assertThat(dump).contains("text \"Plugins\"").contains("text \"acme\"").contains("text \"1.0.0\"")
                .contains("text \"1 skill, 1 command, 1 MCP server\"").contains("text \"Not used here: hooks\"");
        assertThat(dump).contains("text \"MCP servers\"").contains("text \"docs\"").contains("text \"db\"")
                .contains("text \"Starts with the next request\"");
        assertThat(dump).contains("text \"Skills\"").contains("text \"acme:check\"").contains("text \"notes\"")
                .contains("text \"You\"");
        assertThat(dump).contains("text \"Commands\"").contains("text \"acme:fix\"");
        assertThat(dump).contains("text \"Subagents\"").contains("text \"reviewer\"").contains("text \"Project\"");
    }

    @Test
    void aPluginsSwitchTurnsItOffAndTheAgentIsBuiltAgain() throws IOException {
        var app = start();
        app.send(new Customize.Turn("acme", false)).settle();
        assertThat(store.index().plugin("acme").orElseThrow().enabled()).isFalse();
        assertThat(reloads.get()).isEqualTo(1);
        var dump = app.dump();
        assertThat(dump).contains("text \"Off\"").doesNotContain("text \"acme:check\"").doesNotContain("text \"db\"");
        app.send(new Customize.Turn("acme", true)).settle();
        assertThat(app.dump()).contains("text \"acme:check\"");
        app.send(new Customize.Turn("gone", true)).settle();
        assertThat(app.dump()).contains("Could not turn gone on");
    }

    @Test
    void aRowOpensItsFileInTheEditor() {
        var app = start();
        app.press("notes").settle();
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
        assertThat(app.dump()).contains("Take notes.");
    }

    @Test
    void theServersSayHowTheyConnected() {
        connections = new AgentSetup.Connections(true, Map.of("docs", List.of("search", "read")),
                Map.of("plugin:acme:db", "node: command not found"));
        var setup = AgentSetup.read(settings, root, store, connections);
        assertThat(setup.servers()).extracting(AgentSetup.Server::shortName, AgentSetup.Server::state)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("docs", AgentSetup.State.CONNECTED),
                        org.assertj.core.groups.Tuple.tuple("db", AgentSetup.State.FAILED));
        assertThat(setup.servers().get(1).origin().label()).isEqualTo("acme");
        var app = start();
        assertThat(app.dump()).contains("text \"2 tools\"").contains("text \"node: command not found\"");
    }

    @Test
    void theBackendsThatReadTheirOwnSettingsSaySo() {
        assertThat(Customize.note(AgentSettings.Provider.CLAUDE_CODE)).get().asString().contains("~/.claude");
        assertThat(Customize.note(AgentSettings.Provider.CODEX)).get().asString().contains("~/.codex");
        assertThat(Customize.note(AgentSettings.Provider.ANTHROPIC)).isEmpty();
        assertThat(AgentSetup.EMPTY.count()).isEmpty();
    }
}
