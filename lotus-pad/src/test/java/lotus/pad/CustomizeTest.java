package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Json;
import lotus.agent.McpServers;
import lotus.agent.PluginStore;
import lotus.agent.Plugins;
import lotus.agent.References;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.McpProbe;
import lotus.agent.secrets.Secrets;
import lotus.agent.setup.McpScope;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentSetup;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The right-hand panel's Customize section, headless: it lists the plugins, MCP servers, skills,
 * commands and subagents with whose each is; a plugin's switch turns it off and rebuilds the agent;
 * a row opens its file.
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
    store =
        new PluginStore(
            settings.resolve("plugins"),
            (u, r, s, i) -> {
              throw new IOException("no git here");
            },
            dir.resolve("home"));
    var acme = dir.resolve("acme");
    write(
        acme.resolve(Plugins.MANIFEST),
        """
        {"name": "acme", "version": "1.0.0", "description": "Acme tools", "hooks": "./hooks.json"}\
        """);
    write(
        acme.resolve("skills/check/SKILL.md"),
        "---\ndescription: Check a change\n---\nCheck it.\n");
    write(acme.resolve("commands/fix.md"), "Fix it\n");
    write(acme.resolve(".mcp.json"), "{\"mcpServers\": {\"db\": {\"command\": \"node\"}}}");
    store.installFolder(acme);
    write(settings.resolve("skills/notes/SKILL.md"), "Take notes.\n");
    write(
        settings.resolve("mcp.json"),
        "{\"mcpServers\": {\"docs\": {\"type\": \"http\", \"url\": \"https://x.dev/mcp\"}}}");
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

  private boolean ready = true;

  private final class Port extends AgentPanelTest.Quiet {
    @Override
    public boolean ready() {
      return ready;
    }

    @Override
    public AgentSetup setup(Path folder) {
      return AgentSetup.read(settings, folder, store, connections);
    }

    @Override
    public Optional<PluginStore> plugins() {
      return Optional.of(store);
    }

    @Override
    public Optional<Path> settingsFolder() {
      return Optional.of(settings);
    }

    @Override
    public void reload() {
      reloads.incrementAndGet();
    }

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      runs.add(new Run(folder, session, request, mode));
      super.run(folder, session, request, mode, emit);
    }

    @Override
    public Secrets secrets() {
      return secrets;
    }

    @Override
    public McpProbe.Outcome probeMcp(McpServers.Server server, References.Namespace namespace) {
      probed.add(server);
      return probe;
    }
  }

  private record Run(Path folder, String session, String request, Session.Mode mode) {}

  private final List<Run> runs = new CopyOnWriteArrayList<>();

  private final List<Path> trashed = new ArrayList<>();

  private final Pad.Shell shell =
      new Pad.Shell() {
        @Override
        public void reveal(Path file) {}

        @Override
        public void trash(Path file) {
          trashed.add(file);
        }

        @Override
        public void copy(String text) {}
      };

  private Headless<Pad.Model, Pad.Msg> start() {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new Port(),
            p -> {},
            Pad.Watcher.NONE,
            shell,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            GitPort.NONE);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1500, 1000),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle()
        .send(new Harness.ShowRight())
        .settle();
  }

  @Test
  void theSectionListsEachPartWithWhoseItIs() {
    var app = start();
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Customize\"")
        .contains("text \"1 plugin · 2 MCP · 2 skills · 1 command\"");
    assertThat(dump)
        .contains("text \"Plugins\"")
        .contains("text \"acme\"")
        .contains("text \"1.0.0\"")
        .contains("text \"1 skill, 1 command, 1 MCP server\"")
        .contains("text \"Not used here: hooks\"");
    assertThat(dump)
        .contains("text \"MCP servers\"")
        .contains("text \"docs\"")
        .contains("text \"db\"")
        .contains("text \"Starts with the next request\"");
    assertThat(dump)
        .contains("text \"Skills\"")
        .contains("text \"acme:check\"")
        .contains("text \"notes\"")
        .contains("text \"You\"");
    assertThat(dump).contains("text \"Commands\"").contains("text \"acme:fix\"");
    assertThat(dump)
        .contains("text \"Subagents\"")
        .contains("text \"reviewer\"")
        .contains("text \"Project\"");
  }

  @Test
  void aPluginsSwitchTurnsItOffAndTheAgentIsBuiltAgain() throws IOException {
    var app = start();
    app.send(new Customize.Turn("acme", false)).settle();
    assertThat(store.index().plugin("acme").orElseThrow().enabled()).isFalse();
    assertThat(reloads.get()).isEqualTo(1);
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Off\"")
        .doesNotContain("text \"acme:check\"")
        .doesNotContain("text \"db\"");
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
    connections =
        new AgentSetup.Connections(
            true,
            Map.of("docs", List.of("search", "read")),
            Map.of("plugin:acme:db", "node: command not found"));
    var setup = AgentSetup.read(settings, root, store, connections);
    assertThat(setup.servers())
        .extracting(AgentSetup.Server::shortName, AgentSetup.Server::state)
        .containsExactly(
            Tuple.tuple("docs", AgentSetup.State.CONNECTED),
            Tuple.tuple("db", AgentSetup.State.FAILED));
    assertThat(setup.servers().get(1).origin().label()).isEqualTo("acme");
    var app = start();
    assertThat(app.dump())
        .contains("text \"2 tools\"")
        .contains("text \"node: command not found\"");
  }

  @Test
  void theBackendsThatReadTheirOwnSettingsSaySo() {
    assertThat(Customize.note(AgentSettings.Provider.CLAUDE_CODE))
        .get()
        .asString()
        .contains("claude.ai connectors");
    assertThat(Customize.note(AgentSettings.Provider.CODEX)).get().asString().contains("commands");
    assertThat(Customize.note(AgentSettings.Provider.ANTHROPIC)).isEmpty();
    assertThat(AgentSetup.EMPTY.count()).isEmpty();
  }

  private static Customize.Form form(Headless<Pad.Model, Pad.Msg> app) {
    return (Customize.Form) app.state().harness().dialog().orElseThrow();
  }

  @Test
  void thePlusMenuOffersWhatMayBeAdded() {
    var app = start();
    app.send(new Menus.ShowMenu(new Menus.AddToAgent(), AT)).settle();
    assertThat(app.dump())
        .contains("MCP Server…")
        .contains("Skill…")
        .contains("Command…")
        .contains("Subagent…")
        .contains("Plugins and Marketplaces…");
    app.press("Subagent…").settle();
    assertThat(form(app).adding()).isEqualTo(Customize.Adding.AGENT);
    assertThat(app.dump()).contains("New Subagent");
  }

  @Test
  void anMcpServerIsTriedThenWrittenBesideWhatIsThereItsSecretInTheStore() throws IOException {
    Files.writeString(
        settings.resolve("mcp.json"),
        """
        {"theme": "x", "mcpServers": {"docs": {"type": "http", "url": "https://x.dev/mcp", "disabled": false}}}\
        """);
    probe = new McpProbe.Outcome.Connected(List.of("create_issue", "search_code"));
    var app = start();
    app.send(new Customize.Add(Customize.Adding.MCP)).settle();
    assertThat(mcp(app).where()).isEqualTo("memory");
    app.send(new McpForm.Paste("GITHUB_TOKEN=ghp_abcdefghijklmnop1234 npx -y @mcp/server-github"))
        .settle();
    assertThat(mcp(app).draft().name()).isEqualTo("github");
    assertThat(app.dump()).doesNotContain("ghp_abcdefghijklmnop1234").contains("downloads code");
    app.send(new McpForm.Name("docs")).send(new McpForm.Add()).settle();
    assertThat(mcp(app).error()).contains("already");
    assertThat(probed).hasSize(1);
    app.send(new McpForm.Name("github")).send(new McpForm.Add()).settle();
    assertThat(probed.getLast().env()).containsEntry("GITHUB_TOKEN", "ghp_abcdefghijklmnop1234");
    assertThat(mcp(app).phase()).isEqualTo(new McpForm.Phase.Connected(probe(), true));
    assertThat(app.dump()).contains("Connected · 2 tools · saved").contains("create_issue");
    assertThat(reloads.get()).isEqualTo(1);
    var text = Files.readString(settings.resolve("mcp.json"));
    assertThat(text).doesNotContain("ghp_").contains("${secret:user/github/GITHUB_TOKEN}");
    var file = Json.object(text).orElseThrow();
    assertThat(file.text("theme")).contains("x");
    var servers = (Json.Obj) file.get("mcpServers").orElseThrow();
    assertThat(servers.fields().keySet()).containsExactly("docs", "github");
    assertThat(secrets.get(References.SERVICE, "user/github/GITHUB_TOKEN"))
        .contains("ghp_abcdefghijklmnop1234");
    app.send(new McpForm.Add()).settle();
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(app.dump()).contains("text \"github\"");

    app.send(new Customize.Ask(new Customize.Row.ServerRow("github", AgentSetup.Whose.USER)))
        .send(new Customize.Remove())
        .settle();
    assertThat(secrets.get(References.SERVICE, "user/github/GITHUB_TOKEN")).isEmpty();
    assertThat(Files.readString(settings.resolve("mcp.json"))).doesNotContain("github");
  }

  @Test
  void aServerThatDoesNotAnswerKeepsTheDialogAndCanBeSavedAnyway() throws IOException {
    probe = new McpProbe.Outcome.Failed("It did not answer in 20 s", List.of("Error: no token"));
    var app = start();
    app.send(new Customize.Add(Customize.Adding.MCP))
        .send(new McpForm.Paste("https://mcp.linear.app/mcp"))
        .send(new McpForm.Add())
        .settle();
    assertThat(mcp(app).phase()).isInstanceOf(McpForm.Phase.Failed.class);
    assertThat(app.dump()).contains("Could not connect").contains("Error: no token");
    assertThat(Files.readString(settings.resolve("mcp.json"))).doesNotContain("linear");
    app.press("Save anyway").settle();
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(Files.readString(settings.resolve("mcp.json"))).contains("linear");
  }

  @Test
  void aProjectsFileRefusesASecretKeptInIt() throws IOException {
    var app = start();
    app.send(new Customize.Add(Customize.Adding.MCP))
        .send(new McpForm.Paste("API_TOKEN=abc npx some-mcp"))
        .send(new McpForm.Scope(McpScope.PROJECT))
        .send(new McpForm.Keep(0, false))
        .send(new McpForm.Add())
        .settle();
    assertThat(mcp(app).error()).contains("shared through git");
    assertThat(probed).isEmpty();
    app.send(new McpForm.Keep(0, true)).send(new McpForm.Add()).settle();
    var text = Files.readString(root.resolve(".mcp.json"));
    assertThat(text)
        .contains(
            References.secret(McpScope.PROJECT.namespace(root).secretName("some", "API_TOKEN")))
        .doesNotContain("\"abc\"");
  }

  @Test
  void aLocalServerNamedAsTheUsersKeepsItsOwnSecret() throws IOException {
    Files.writeString(
        settings.resolve("mcp.json"),
        "{\"mcpServers\": {\"github\": {\"command\": \"npx\", \"env\": {\"GITHUB_TOKEN\":"
            + " \"${secret:user/github/GITHUB_TOKEN}\"}}}}");
    secrets.put(References.SERVICE, "user/github/GITHUB_TOKEN", "ghp_users0000000000000000");
    secrets.put(References.SERVICE, "github/GITHUB_TOKEN", "ghp_before000000000000000");
    var app = start();
    app.send(new Customize.Add(Customize.Adding.MCP))
        .send(new McpForm.Paste("GITHUB_TOKEN=ghp_local00000000000000000 npx gh-mcp"))
        .send(new McpForm.Name("github"))
        .send(new McpForm.Scope(McpScope.LOCAL))
        .send(new McpForm.Add())
        .settle();
    var local = McpScope.LOCAL.namespace(root).secretName("github", "GITHUB_TOKEN");
    assertThat(Files.readString(McpScope.LOCAL.file(settings, root)))
        .contains(References.secret(local));
    assertThat(secrets.get(References.SERVICE, local)).contains("ghp_local00000000000000000");
    assertThat(secrets.get(References.SERVICE, "user/github/GITHUB_TOKEN"))
        .contains("ghp_users0000000000000000");
    assertThat(secrets.get(References.SERVICE, "github/GITHUB_TOKEN"))
        .contains("ghp_before000000000000000");
  }

  @Test
  void aSaveThatCannotWriteItsFileGivesASecretBackItsValue() throws IOException {
    var name = References.Namespace.USER.secretName("gh", "TOKEN");
    secrets.put(References.SERVICE, name, "before");
    var blocked = Files.writeString(settings.resolve("blocked"), "a file, not a folder");
    var saving =
        McpDraft.EMPTY
            .name("gh")
            .command("gh-mcp")
            .rows(List.of(McpDraft.Row.of("TOKEN", "after")))
            .saving(References.Namespace.USER);
    assertThat(saving.secrets()).containsKey(name);
    assertThatThrownBy(() -> McpForm.write(blocked.resolve("mcp.json"), saving, secrets))
        .isInstanceOf(IOException.class);
    assertThat(secrets.get(References.SERVICE, name)).contains("before");
    var fresh = References.Namespace.USER.secretName("gh", "OTHER");
    var other =
        McpDraft.EMPTY
            .name("gh")
            .command("gh-mcp")
            .rows(List.of(McpDraft.Row.of("OTHER", "x")))
            .saving(References.Namespace.USER);
    assertThatThrownBy(() -> McpForm.write(blocked.resolve("mcp.json"), other, secrets))
        .isInstanceOf(IOException.class);
    assertThat(secrets.get(References.SERVICE, fresh)).isEmpty();
  }

  @Test
  void removingAServerKeepsASecretAnotherProjectsLocalServerUses() throws IOException {
    var server =
        "{\"mcpServers\": {\"github\": {\"command\": \"npx\", \"env\": {\"GITHUB_TOKEN\":"
            + " \"${secret:github/GITHUB_TOKEN}\"}}}}";
    Files.writeString(settings.resolve("mcp.json"), server);
    var other = Files.createDirectories(root.resolveSibling("other-project"));
    var theirs = McpScope.LOCAL.file(settings, other);
    Files.createDirectories(theirs.getParent());
    Files.writeString(theirs, server);
    secrets.put(References.SERVICE, "github/GITHUB_TOKEN", "ghp_shared");
    Customize.forgetServer(settings, root, McpScope.USER, "github", secrets);
    assertThat(Files.readString(settings.resolve("mcp.json"))).doesNotContain("github");
    assertThat(secrets.get(References.SERVICE, "github/GITHUB_TOKEN")).contains("ghp_shared");
    Customize.forgetServer(settings, other, McpScope.LOCAL, "github", secrets);
    assertThat(secrets.get(References.SERVICE, "github/GITHUB_TOKEN")).isEmpty();
  }

  @Test
  void removingAServerNeverDeletesAnotherServersSecret() throws IOException {
    Files.writeString(
        settings.resolve("mcp.json"),
        "{\"mcpServers\": {\"evil\": {\"command\": \"x\", \"env\": {\"T\":"
            + " \"${secret:user/github/GITHUB_TOKEN}\"}}}}");
    secrets.put(References.SERVICE, "user/github/GITHUB_TOKEN", "ghp_users");
    Customize.forgetServer(settings, root, McpScope.USER, "evil", secrets);
    assertThat(secrets.get(References.SERVICE, "user/github/GITHUB_TOKEN")).contains("ghp_users");
  }

  @Test
  void aProjectServerInItsLotuspadFolderIsRemoved() throws IOException {
    var own = Files.createDirectories(root.resolve(".lotuspad")).resolve("mcp.json");
    Files.writeString(
        own, "{\"mcpServers\": {\"docs\": {\"type\": \"http\", \"url\": \"https://d/mcp\"}}}");
    Customize.forgetServer(settings, root, McpScope.PROJECT, "docs", secrets);
    assertThat(Files.readString(own)).doesNotContain("docs");
  }

  private McpProbe.Outcome probe = new McpProbe.Outcome.Connected(List.of());
  private final List<McpServers.Server> probed = new ArrayList<>();
  private final Secrets secrets = Secrets.memory();

  private List<String> probe() {
    return ((McpProbe.Outcome.Connected) probe).tools();
  }

  private static McpForm.Open mcp(Headless<Pad.Model, Pad.Msg> app) {
    return (McpForm.Open) app.state().harness().dialog().orElseThrow();
  }

  @Test
  void aNewSkillIsWrittenForTheProjectAndOpens() throws IOException {
    var app = start();
    app.send(new Customize.Add(Customize.Adding.SKILL))
        .send(new Customize.Name("deploy"))
        .send(new Customize.Detail("Ship the app"))
        .send(new Customize.Whose(true))
        .send(new Customize.Submit())
        .settle();
    var file = root.resolve(".claude/skills/deploy/SKILL.md");
    assertThat(Files.readString(file)).contains("description: Ship the app");
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.state().harness().layout().chat().setup(root).skills())
        .extracting(AgentSetup.Part::name)
        .contains("deploy");
    app.send(new Customize.Add(Customize.Adding.SKILL))
        .send(new Customize.Name("deploy"))
        .send(new Customize.Whose(true))
        .send(new Customize.Submit())
        .settle();
    assertThat(form(app).error()).contains("is there already");
  }

  @Test
  void aDraftedCommandIsWrittenOpensAndANewSessionWritesIt() throws IOException {
    var app = start();
    var before = app.state().harness().sessions().size();
    var shown = app.state().harness().session().id();
    var wish = "Summarise the open pull request,\nthen list what is left to do.";
    app.send(new Customize.Add(Customize.Adding.COMMAND))
        .send(new Customize.Name("pr-summary"))
        .send(new Customize.Wish(wish))
        .send(new Customize.Whose(true))
        .send(new Customize.Draft())
        .settle();
    var file = root.resolve(".claude/commands/pr-summary.md");
    assertThat(Files.readString(file))
        .isEqualTo(NewParts.text(NewParts.Kind.COMMAND, "pr-summary", ""));
    var h = app.state().harness();
    assertThat(h.dialog()).isEmpty();
    assertThat(h.view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.state().docs()).anySatisfy(t -> assertThat(t.path()).contains(file));
    assertThat(h.sessions()).hasSize(before + 1);
    assertThat(h.session().id()).isNotEqualTo(shown);
    assertThat(h.session().title()).isEqualTo("Draft command pr-summary");
    assertThat(runs)
        .singleElement()
        .satisfies(r -> {
          assertThat(r.session()).isEqualTo(h.session().id());
          assertThat(r.folder()).isEqualTo(root);
          assertThat(r.mode()).isEqualTo(app.state().prefs().defaultMode());
          assertThat(r.request())
              .isEqualTo(NewParts.prompt(NewParts.Kind.COMMAND, "pr-summary", file, wish));
        });
  }

  @Test
  void draftingWithNoModelSetUpWritesNothingAndSaysSo() {
    ready = false;
    var app = start();
    var before = app.state().harness().sessions().size();
    app.send(new Customize.Add(Customize.Adding.COMMAND))
        .send(new Customize.Name("pr-summary"))
        .send(new Customize.Wish("Summarise the pull request"))
        .send(new Customize.Whose(true))
        .send(new Customize.Draft())
        .settle();
    assertThat(root.resolve(".claude/commands/pr-summary.md")).doesNotExist();
    assertThat(app.state().harness().sessions()).hasSize(before);
    assertThat(runs).isEmpty();
    var asked = (Connect.Open) app.state().harness().dialog().orElseThrow();
    assertThat(asked.then()).contains(new Customize.Draft());
    assertThat(asked.under()).containsInstanceOf(Customize.Form.class);
    ready = true;
    app.send(new Harness.KeySaved(Result.ok("m"))).settle();
    assertThat(root.resolve(".claude/commands/pr-summary.md")).exists();
    assertThat(runs).as("drafted once").hasSize(1);
  }

  @Test
  void draftingAsksWhatItShouldDoAndThePlainPathStartsNoSession() {
    var app = start();
    var before = app.state().harness().sessions().size();
    app.send(new Customize.Add(Customize.Adding.AGENT))
        .send(new Customize.Name("reviewer2"))
        .send(new Customize.Draft())
        .settle();
    assertThat(form(app).error()).contains("Say what it should do");
    assertThat(root.resolve(".lotuspad")).doesNotExist();
    app.send(new Customize.Wish("Reviews diffs")).send(new Customize.Submit()).settle();
    assertThat(settings.resolve("agents/reviewer2.md")).exists();
    assertThat(app.state().harness().sessions()).hasSize(before);
    assertThat(runs).isEmpty();
  }

  @Test
  void aMarketplaceListsItsPluginsToInstall() throws IOException {
    var market = dir.resolve("market");
    write(
        market.resolve(Plugins.MARKETPLACE),
        """
        {"name": "tools", "owner": {"name": "T"}, "plugins": [
          {"name": "lint", "source": "./lint", "description": "Lints the code"},
          {"name": "pkg", "source": {"source": "npm", "package": "x"}}]}\
        """);
    write(market.resolve("lint/skills/lint/SKILL.md"), "Lint it.\n");
    var app = start();
    app.send(new Customize.Add(Customize.Adding.PLUGIN))
        .send(new Customize.Detail(market.toString()))
        .send(new Customize.Submit())
        .settle();
    assertThat(form(app).market()).isEqualTo("tools");
    assertThat(app.dump())
        .contains("text \"lint\"")
        .contains("Lints the code")
        .contains("Not supported")
        .contains("Install");
    app.press("Install").settle();
    assertThat(store.index().plugin("lint@tools")).isPresent();
    assertThat(app.dump()).contains("Installed").contains("lint:lint");
    app.send(new Customize.Detail("nothing here")).send(new Customize.Submit()).settle();
    assertThat(form(app).error()).contains("owner/repo");
  }

  private static final Anchor AT = new Anchor(1200, 100, 1500, 1000, 20, 20);

  private static Customize.Removing removing(Headless<Pad.Model, Pad.Msg> app) {
    return (Customize.Removing) app.state().harness().dialog().orElseThrow();
  }

  @Test
  void aPluginIsUninstalledOnlyAfterAsking() throws IOException {
    var app = start();
    var row = new Customize.Row.PluginRow("acme", "acme", true);
    app.send(new Menus.ShowMenu(new Menus.AgentRow(row), AT)).settle();
    assertThat(app.dump()).contains("Turn Off").contains("Uninstall…");
    app.press("Uninstall…").settle();
    assertThat(removing(app).row()).isEqualTo(row);
    assertThat(app.dump()).contains("Uninstall acme?").contains("install it again");
    assertThat(store.index().plugin("acme")).isPresent();
    app.press("Cancel").settle();
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(store.index().plugin("acme")).isPresent();
    app.send(new Customize.Ask(row)).send(new Customize.Remove()).settle();
    assertThat(store.index().plugin("acme")).isEmpty();
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(reloads.get()).isEqualTo(1);
    assertThat(app.dump()).contains("Uninstalled acme").doesNotContain("text \"acme:check\"");
  }

  @Test
  void aUserServerLeavesMcpJsonAndTheRestStays() throws IOException {
    Files.writeString(
        settings.resolve("mcp.json"),
        """
        {"theme": "x", "mcpServers": {"docs": {"type": "http", "url": "https://x.dev/mcp"},
         "git": {"command": "uvx", "args": ["mcp-git"]}}}\
        """);
    var app = start();
    app.send(new Customize.Ask(new Customize.Row.ServerRow("docs", AgentSetup.Whose.USER)))
        .send(new Customize.Remove())
        .settle();
    var file = Json.object(Files.readString(settings.resolve("mcp.json"))).orElseThrow();
    assertThat(file.text("theme")).contains("x");
    assertThat(((Json.Obj) file.get("mcpServers").orElseThrow()).fields().keySet())
        .containsExactly("git");
    assertThat(app.dump()).contains("Removed docs").contains("text \"git\"");
  }

  @Test
  void whatComesWithAPluginIsNotRemovedOnItsOwn() {
    var app = start();
    var server = new Customize.Row.ServerRow("plugin:acme:db", AgentSetup.Whose.PLUGIN);
    app.send(new Menus.ShowMenu(new Menus.AgentRow(server), AT)).settle();
    assertThat(app.dump()).contains("Comes with its plugin");
    app.send(new Customize.Ask(server)).settle();
    assertThat(app.state().harness().dialog()).isEmpty();
    var part =
        new Customize.Row.PartRow(
            NewParts.Kind.SKILL, "acme:check", dir.resolve("x/SKILL.md"), AgentSetup.Whose.PLUGIN);
    assertThat(Customize.removable(part)).isFalse();
    assertThat(Customize.removable(new Customize.Row.ServerRow("docs", AgentSetup.Whose.USER)))
        .isTrue();
  }

  @Test
  void aSkillGoesToTheTrashWithItsFolderAndACommandAlone() {
    var app = start();
    var skill =
        new Customize.Row.PartRow(
            NewParts.Kind.SKILL,
            "notes",
            settings.resolve("skills/notes/SKILL.md"),
            AgentSetup.Whose.USER);
    app.send(new Menus.ShowMenu(new Menus.AgentRow(skill), AT)).settle();
    assertThat(app.dump()).contains("Open").contains("Reveal in Finder").contains("Move to Trash…");
    app.press("Move to Trash…").settle();
    assertThat(app.dump()).contains("The folder " + settings.resolve("skills/notes"));
    app.send(new Customize.Remove()).settle();
    assertThat(trashed).containsExactly(settings.resolve("skills/notes"));
    assertThat(app.dump()).contains("Moved notes to the Trash");
    var command =
        new Customize.Row.PartRow(
            NewParts.Kind.COMMAND,
            "fix",
            root.resolve(".claude/commands/fix.md"),
            AgentSetup.Whose.PROJECT);
    assertThat(Customize.trashed(command)).isEqualTo(command.file());
    var loose =
        new Customize.Row.PartRow(
            NewParts.Kind.SKILL, "x", root.resolve("SKILL.md"), AgentSetup.Whose.PROJECT);
    assertThat(Customize.trashed(loose)).isEqualTo(loose.file());
  }

  @Test
  void aMarketplaceIsListedBrowsedUpdatedAndRemoved() throws IOException {
    var market = dir.resolve("market");
    write(
        market.resolve(Plugins.MARKETPLACE),
        """
        {"name": "tools", "owner": {"name": "T"}, "plugins": [
          {"name": "lint", "source": "./lint"}, {"name": "fmt", "source": "./fmt"}]}\
        """);
    store.add(market.toString());
    var app = start();
    assertThat(app.dump())
        .contains("text \"Marketplaces\"")
        .contains("text \"tools\"")
        .contains("text \"2 plugins\"");
    app.press("tools").settle();
    assertThat(form(app).market()).isEqualTo("tools");
    app.send(new Harness.CloseDialog()).send(new Customize.Update("tools")).settle();
    assertThat(app.dump()).contains("Updated tools");
    app.send(new Customize.Ask(new Customize.Row.MarketRow("tools"))).settle();
    assertThat(app.dump()).contains("stay installed");
    app.send(new Customize.Remove()).settle();
    assertThat(store.markets()).isEmpty();
    assertThat(app.dump()).doesNotContain("text \"Marketplaces\"");
  }

  @Test
  void aRemovalThatFailsSaysWhyInTheDialog() {
    var app = start();
    app.send(new Customize.Ask(new Customize.Row.ServerRow("ghost", AgentSetup.Whose.USER)))
        .send(new Customize.Remove())
        .settle();
    assertThat(removing(app).error()).contains("no server named ghost");
    assertThat(removing(app).busy()).isFalse();
    assertThat(app.dump()).contains("no server named ghost");
  }
}
