package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import lotus.agent.scope.SkillFiles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Marketplaces added and plugins installed on disk, and the agent reading the parts of those that are on. */
class PluginStoreTest {

    private Path dir;
    private PluginStore store;
    private final Map<String, Path> repos = new java.util.HashMap<>();
    private final List<String> fetched = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        dir = Files.createTempDirectory("lotus-plugins");
        PluginStore.Git git = (url, ref, sha, into) -> {
            fetched.add(url + (ref.isEmpty() ? "" : "#" + ref));
            var from = repos.get(url);
            if (from == null) {
                throw new IOException("git clone failed: repository not found");
            }
            copy(from, into);
        };
        store = new PluginStore(dir.resolve("home/.lotuspad/plugins"), git, dir.resolve("home"));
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

    private static void copy(Path from, Path to) throws IOException {
        try (var walk = Files.walk(from)) {
            for (var p : walk.toList()) {
                var target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target);
                }
            }
        }
    }

    /** A marketplace folder with a plugin of every part, one without a manifest, one in git, one as a package. */
    private Path market() throws IOException {
        var m = dir.resolve("home/markets/acme");
        write(m.resolve(Plugins.MARKETPLACE), """
                {"name": "acme", "owner": {"name": "Acme"}, "plugins": [
                  {"name": "review", "source": "./plugins/review", "description": "Reviews code", "version": "0.1.0"},
                  {"name": "bare", "source": "./plugins/bare", "description": "No manifest", "commands": ["./cmds"]},
                  {"name": "remote", "source": {"source": "github", "repo": "acme/remote", "ref": "v1"}},
                  {"name": "pkg", "source": {"source": "npm", "package": "@acme/pkg"}},
                  {"name": "link", "source": "./plugins/link"}
                ]}""");
        var review = m.resolve("plugins/review");
        write(review.resolve(Plugins.MANIFEST), """
                {"name": "review", "version": "1.0.0", "description": "Reviews",
                 "mcpServers": {"lint": {"command": "${CLAUDE_PLUGIN_ROOT}/bin/lint", "args": ["--cache", "${CLAUDE_PLUGIN_DATA}"]}},
                 "hooks": "./hooks/hooks.json"}""");
        write(review.resolve(".mcp.json"), """
                {"mcpServers": {"db": {"command": "node", "args": ["${CLAUDE_PLUGIN_ROOT}/db.js"]}}}""");
        write(review.resolve("skills/check/SKILL.md"), """
                ---
                description: Check a change
                ---
                Run ${CLAUDE_PLUGIN_ROOT}/bin/check.""");
        write(review.resolve("commands/fix.md"), "---\ndescription: Fix it\n---\nFix $ARGUMENTS with ${CLAUDE_PLUGIN_ROOT}/fix.sh\n");
        write(review.resolve("commands/git/push.md"), "Push the branch\n");
        write(review.resolve("agents/helper.md"), "---\ndescription: Helps\ntools: read\n---\nUse ${CLAUDE_PLUGIN_ROOT}.\n");
        write(review.resolve(".git/config"), "not copied");
        write(m.resolve("plugins/bare/cmds/hello.md"), "Say hello\n");
        var outside = dir.resolve("outside");
        write(outside.resolve("secret.md"), "secret");
        Files.createSymbolicLink(m.resolve("plugins/link"), outside);
        var remote = dir.resolve("repos/remote");
        write(remote.resolve("skills/deploy/SKILL.md"), "Deploy the app.\n");
        repos.put("https://github.com/acme/remote.git", remote);
        return m;
    }

    @Test
    void aMarketplaceInAFolderIsReadWhereItIsAndItsPluginsInstall() throws IOException {
        market();
        var shelf = store.addMarket(Plugins.Where.parse("~/markets/acme").orElseThrow());
        assertThat(shelf.market()).isEqualTo(new PluginIndex.Market("acme", "~/markets/acme"));
        assertThat(shelf.list().orElseThrow().plugins()).extracting(Plugins.Entry::name)
                .containsExactly("review", "bare", "remote", "pkg", "link");
        assertThat(fetched).isEmpty();

        var review = store.install("acme", "review");
        assertThat(review.entry()).isEqualTo(new PluginIndex.Plugin("review", "acme", "1.0.0", true));
        assertThat(review.root()).isEqualTo(store.root().resolve("installed/acme/review"));
        assertThat(review.root().resolve("skills/check/SKILL.md")).exists();
        assertThat(review.root().resolve(".git")).doesNotExist();
        assertThat(review.manifest().unused()).containsExactly("hooks");

        var bare = store.install("acme", "bare");
        assertThat(bare.manifest().commandPaths()).containsExactly("./cmds");
        assertThat(bare.root().resolve(Plugins.MANIFEST)).exists();

        assertThat(store.installed().plugins()).extracting(p -> p.entry().id()).containsExactly("bare@acme", "review@acme");
        assertThat(store.installed().plugins().get(0).manifest().commandPaths()).containsExactly("./cmds");
        assertThat(store.installed().problems()).isEmpty();
    }

    @Test
    void addTakesAMarketplaceOrAPluginFolderOrSaysWhy() throws IOException {
        market();
        assertThat(store.add("~/markets/acme")).isInstanceOf(PluginStore.Added.Market.class);
        write(dir.resolve("home/tools/skills/x/SKILL.md"), "X\n");
        var plugin = (PluginStore.Added.Plugin) store.add("~/tools");
        assertThat(plugin.installed().entry().id()).isEqualTo("tools");
        assertThat(org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> store.add("not a place"))
                .getMessage()).contains("owner/repo");
        assertThat(org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> store.add("~/nowhere"))
                .getMessage()).contains("is not a folder");
        assertThat(org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> store.add("acme/missing"))
                .getMessage()).contains("not found");
    }

    @Test
    void aMarketplaceInGitIsFetchedAndSoAreItsPluginsInGit() throws IOException {
        var m = market();
        repos.put("https://github.com/acme/market.git", m);
        var shelf = store.addMarket(Plugins.Where.parse("acme/market#main").orElseThrow());
        assertThat(fetched).containsExactly("https://github.com/acme/market.git#main");
        assertThat(store.folder(shelf.market())).isEqualTo(store.root().resolve("markets/acme"));
        assertThat(store.root().resolve("markets/acme").resolve(Plugins.MARKETPLACE)).exists();

        var remote = store.install("acme", "remote");
        assertThat(fetched).last().isEqualTo("https://github.com/acme/remote.git#v1");
        assertThat(remote.root().resolve("skills/deploy/SKILL.md")).exists();

        store.removeMarket("acme");
        assertThat(store.root().resolve("markets/acme")).doesNotExist();
        assertThat(store.index().markets()).isEmpty();
        assertThat(store.installed().plugins()).extracting(p -> p.entry().id()).containsExactly("remote@acme");
    }

    @Test
    void whatCannotBeInstalledSaysWhyAndLeavesWhatWasThere() throws IOException {
        market();
        store.addMarket(Plugins.Where.parse("~/markets/acme").orElseThrow());
        store.install("acme", "review");
        var before = store.index();
        assertThatThrownBy(() -> store.install("acme", "pkg")).hasMessageContaining("comes as npm");
        assertThatThrownBy(() -> store.install("acme", "link")).hasMessageContaining("leads outside");
        assertThatThrownBy(() -> store.install("acme", "nothing")).hasMessageContaining("has no plugin nothing");
        assertThatThrownBy(() -> store.install("other", "x")).hasMessageContaining("no marketplace other");
        assertThatThrownBy(() -> store.addMarket(Plugins.Where.parse("acme/missing").orElseThrow()))
                .hasMessageContaining("repository not found");
        assertThatThrownBy(() -> store.addMarket(Plugins.Where.parse("~/nowhere").orElseThrow()))
                .hasMessageContaining("has no " + Plugins.MARKETPLACE);
        assertThat(store.index()).isEqualTo(before);
        assertThat(store.root().resolve("installed/acme/review/skills/check/SKILL.md")).exists();
        try (var staging = Files.list(store.root().resolve(".staging"))) {
            assertThat(staging.toList()).isEmpty();
        }
    }

    @Test
    void aFolderInstallsByItsNameAndPluginsTurnOffAndUninstall() throws IOException {
        var folder = dir.resolve("My Tools");
        write(folder.resolve("commands/go.md"), "Go\n");
        var installed = store.installFolder(folder);
        assertThat(installed.entry().id()).isEqualTo("My-Tools");
        store.enable("My-Tools", false);
        assertThat(store.installed().enabled()).isEmpty();
        store.enable("My-Tools", true);
        assertThat(store.installed().enabled()).hasSize(1);
        Files.createDirectories(store.root().resolve(installed.entry().data()));
        store.uninstall("My-Tools");
        assertThat(store.index().plugins()).isEmpty();
        assertThat(installed.root()).doesNotExist();
        assertThat(store.root().resolve(installed.entry().data())).doesNotExist();
        assertThatThrownBy(() -> store.enable("My-Tools", true)).hasMessageContaining("no plugin");
    }

    /**
     * One plugin kept from two marketplaces gives each of its servers' names once, so no list shows a name twice; the
     * second copy is named as a problem.
     */
    @Test
    void aPluginFromTwoMarketplacesNamesEachServerOnce() throws IOException {
        var folder = dir.resolve("src/airwallex");
        write(folder.resolve(".claude-plugin/plugin.json"), "{\"name\": \"airwallex\", \"version\": \"1\"}");
        write(folder.resolve(".mcp.json"), "{\"mcpServers\": {\"dev\": {\"type\": \"http\", \"url\": \"https://d\"},"
                + " \"prod\": {\"type\": \"http\", \"url\": \"https://p\"}}}");
        store.adopt(folder, "airwallex", "airwallex-marketplace", "1", true);
        store.adopt(folder, "airwallex", "claude-plugins-official", "1", true);

        var servers = PluginStore.servers(store.installed().plugins());
        assertThat(store.installed().plugins()).hasSize(2);
        assertThat(servers.servers()).extracting(McpServers.Server::name)
                .containsExactly("plugin:airwallex:dev", "plugin:airwallex:prod");
        assertThat(servers.problems()).hasSize(2).allMatch(p -> p.startsWith("airwallex@claude-plugins-official"));
    }

    @Test
    void thePartsOfThePluginsOnAreNamedAfterThemWithTheirFoldersPutIn() throws IOException {
        market();
        store.addMarket(Plugins.Where.parse("~/markets/acme").orElseThrow());
        var review = store.install("acme", "review");
        store.install("acme", "bare");
        var on = store.installed().enabled();

        var servers = PluginStore.servers(on);
        assertThat(servers.problems()).isEmpty();
        assertThat(servers.servers()).extracting(McpServers.Server::name)
                .containsExactly("plugin:review:db", "plugin:review:lint");
        var lint = servers.servers().get(1);
        assertThat(lint.command()).isEqualTo(review.root() + "/bin/lint");
        assertThat(lint.args()).containsExactly("--cache", review.data().toString());

        var settings = dir.resolve("home/.lotuspad");
        var project = Files.createDirectories(dir.resolve("project"));
        var files = new SkillFiles(settings, project, () -> store.installed().enabled());
        assertThat(files.skills()).extracting(Skills.Skill::name).containsExactly("review:check");
        assertThat(files.commands()).extracting(Skills.Command::name)
                .containsExactly("bare:hello", "review:fix", "review:git:push");
        assertThat(files.commands().get(1).template()).contains(review.root() + "/fix.sh").doesNotContain("${");
        assertThat(files.agents()).extracting(Skills.AgentDef::name).containsExactly("general", "review:helper");
        assertThat(files.agents().get(1).prompt()).isEqualTo("Use " + review.root() + ".");
        assertThat(files.skill("review:check", "")).contains("Run " + review.root() + "/bin/check.");

        assertThat(new SkillFiles(settings, project).commands()).extracting(Skills.Command::name)
                .contains("review:fix");
        store.enable("review@acme", false);
        assertThat(files.skills()).isEmpty();
        assertThat(PluginStore.servers(store.installed().enabled()).servers()).isEmpty();
    }

    @Test
    void theGitCommandLineClonesABranchAndACommit() throws Exception {
        var repo = dir.resolve("repo");
        write(repo.resolve("a.md"), "one\n");
        git(repo, "init", "-q", "-b", "main");
        git(repo, "add", ".");
        git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "one");
        var first = new String(new ProcessBuilder("git", "rev-parse", "HEAD").directory(repo.toFile()).start()
                .getInputStream().readAllBytes()).strip();
        write(repo.resolve("a.md"), "two\n");
        git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-am", "two");
        git(repo, "config", "uploadpack.allowReachableSHA1InWant", "true");
        var url = repo.toUri().toString();
        PluginStore.Git.CLI.fetch(url, "main", "", dir.resolve("head"));
        assertThat(dir.resolve("head/a.md")).hasContent("two");
        PluginStore.Git.CLI.fetch(url, "", first, dir.resolve("pinned"));
        assertThat(dir.resolve("pinned/a.md")).hasContent("one");
        assertThatThrownBy(() -> PluginStore.Git.CLI.fetch(url, "nope", "", dir.resolve("none")))
                .hasMessageContaining("git clone failed");
    }

    private static void git(Path dir, String... args) throws Exception {
        var command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        assertThat(new ProcessBuilder(command).directory(dir.toFile()).inheritIO().start().waitFor()).isZero();
    }
}
