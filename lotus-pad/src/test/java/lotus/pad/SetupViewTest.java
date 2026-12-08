package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.McpStatus;
import lotus.agent.PluginStore;
import lotus.agent.setup.Importer;
import lotus.agent.setup.Item;
import lotus.agent.setup.SetupStore;
import lotus.agent.setup.Target;
import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.core.TreeDump;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.agent.AgentSetup;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Settings › Skills & MCP, headless (ADR 0082): what Claude Code and Codex had, imported, each row
 * saying where it came from, its switches written globally or for the project, and the Customize
 * section listing what a provider gets. With {@code LOTUS_SHOTS} set to a folder, the page is also
 * drawn there, light and dark.
 */
class SetupViewTest {

  private Path home;
  private Path settings;
  private Path root;
  private SetupStore store;

  @BeforeEach
  void lay() throws IOException {
    home = Files.createTempDirectory("setup-view").toRealPath();
    settings = home.resolve(".lotuspad");
    root = Files.createDirectories(home.resolve("work"));
    var codex = home.resolve(".codex");
    write(
        home.resolve(".claude.json"),
        "{\"mcpServers\": {\"context7\": {\"type\": \"http\", \"url\": \"https://c\"},"
            + " \"icm\": {\"command\": \"icm\", \"args\": [\"serve\"]}}}");
    write(
        home.resolve(".claude/skills/review/SKILL.md"),
        "---\nname: review\ndescription: Reviews\n---\n");
    write(home.resolve(".claude/commands/recall.md"), "Recall $ARGUMENTS\n");
    write(
        home.resolve(".claude/agents/explorer.md"),
        "---\nname: explorer\ndescription: Finds\n---\nFind.\n");
    var plugin = home.resolve(".claude/plugins/cache/official/stripe/1");
    write(
        plugin.resolve(".claude-plugin/plugin.json"), "{\"name\": \"stripe\", \"version\": \"1\"}");
    write(
        plugin.resolve("skills/test-cards/SKILL.md"),
        "---\nname: test-cards\ndescription: Cards\n---\n");
    write(
        home.resolve(".claude/plugins/installed_plugins.json"),
        "{\"plugins\": {\"stripe@official\": [{\"scope\":"
            + " \"user\", \"installPath\": \""
            + plugin
            + "\", \"version\": \"1\"}]}}");
    write(
        home.resolve(".claude/settings.json"), "{\"enabledPlugins\": {\"stripe@official\": true}}");
    write(
        codex.resolve("config.toml"),
        "model = \"gpt-6\"\n[mcp_servers.node_repl]\ncommand = \"node\"\n");
    write(
        codex.resolve("skills/imagegen/SKILL.md"),
        "---\nname: imagegen\ndescription: Images\n---\n");
    write(
        codex.resolve("agents/worker.toml"),
        "name = \"worker\"\ndescription = \"Works\"\n" + "developer_instructions = \"Work.\"\n");
    write(settings.resolve("skills/notes/SKILL.md"), "---\nname: notes\ndescription: Notes\n---\n");
    store = new SetupStore(settings, home, codex);
  }

  @AfterEach
  void clean() throws IOException {
    try (var walk = Files.walk(home)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private static void write(Path file, String text) throws IOException {
    Files.createDirectories(file.getParent());
    Files.writeString(file, text);
  }

  private final class Port extends AgentPanelTest.Quiet {
    private volatile McpStatus.State context7 = McpStatus.State.NEEDS_AUTH;
    volatile boolean said = true;

    @Override
    public Optional<List<McpStatus>> claudeMcp(Path folder) {
      return said ? Optional.of(servers()) : Optional.empty();
    }

    List<McpStatus> servers() {
      return List.of(
          new McpStatus("context7", context7, ""),
          new McpStatus("icm", McpStatus.State.CONNECTED, ""),
          new McpStatus("claude.ai Gmail", McpStatus.State.NEEDS_AUTH, ""));
    }

    @Override
    public Optional<McpStatus> signInClaudeMcp(Path folder, String server, Consumer<String> open) {
      open.accept("https://c.example/authorize");
      context7 = McpStatus.State.CONNECTED;
      return Optional.of(new McpStatus(server, context7, ""));
    }

    @Override
    public AgentSetup setup(Path folder) {
      return AgentSetup.read(
          settings,
          folder,
          PluginStore.of(settings),
          AgentSetup.Connections.NONE,
          Optional.of(store),
          false);
    }

    @Override
    public Optional<SetupStore> setupStore() {
      return Optional.of(store);
    }

    @Override
    public Importer.Result importSetup() {
      return new Importer(store).run();
    }

    @Override
    public Optional<PluginStore> plugins() {
      return Optional.of(PluginStore.of(settings));
    }

    @Override
    public Optional<Path> settingsFolder() {
      return Optional.of(settings);
    }
  }

  private final Port port = new Port();
  private Pad.Env env;

  private Headless<Pad.Model, Pad.Msg> start(Theme theme, Size size, TextMeasurer text) {
    return start(theme, size, text, false);
  }

  private Headless<Pad.Model, Pad.Msg> start(
      Theme theme, Size size, TextMeasurer text, boolean drawn) {
    env = new Pad.Env(() -> {}, Optional::empty, p -> {}, port);
    var program = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN);
    var app =
        drawn
            ? Headless.start(program, size, text, Platform.MAC, true)
            : Headless.start(program, size, text, Platform.MAC);
    return app.settle().send(new Settings.Show(Settings.Section.SETUP)).settle();
  }

  @Test
  void thePageListsWhatWasImportedWithWhereItCameFrom() {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    var dump = app.dump();
    assertThat(dump)
        .contains("text \"Skills & MCP\"")
        .contains("text \"MCP servers (3)\"")
        .contains("text \"context7\"")
        .contains("text \"node_repl\"")
        .contains("text \"From Claude Code\"")
        .contains("text \"From Codex\"")
        .contains("text \"In stripe@official\"")
        .contains("text \"notes\"")
        .contains("text \"Lotuspad\"")
        .contains("claude.ai connectors");
    assertThat(settings.resolve("skills/review/SKILL.md")).exists();
  }

  @Test
  void aSwitchIsWrittenGloballyOrForTheProject() {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    app.send(new SetupView.Flip(Item.skill("review"), Target.CODEX, false, false)).settle();
    assertThat(store.switches(Optional.empty()).on(Item.skill("review"), Target.CODEX)).isFalse();
    assertThat(
            app.state()
                .harness()
                .layout()
                .chat()
                .setup(root)
                .on(Item.skill("review"), Target.CODEX))
        .isFalse();

    app.send(new SetupView.Scope(true)).settle();
    app.send(new SetupView.Flip(Item.skill("review"), Target.CODEX, true, true)).settle();
    assertThat(store.switches(Optional.of(root)).on(Item.skill("review"), Target.CODEX)).isTrue();
    var setup = app.state().harness().layout().chat().setup(root);
    assertThat(setup.on(Item.skill("review"), Target.CODEX)).isTrue();
    assertThat(app.dump()).contains("text \"Inherit\"");
    app.send(new SetupView.Inherit(Item.skill("review"))).settle();
    assertThat(
            app.state()
                .harness()
                .layout()
                .chat()
                .setup(root)
                .on(Item.skill("review"), Target.CODEX))
        .isFalse();
  }

  @Test
  void customizeListsWhatAProviderGets() {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    app.send(new SetupView.Flip(Item.mcp("icm"), Target.CLAUDE_CODE, false, false)).settle();
    var setup = app.state().harness().layout().chat().setup(root);
    assertThat(setup.gets(Target.CLAUDE_CODE).servers())
        .extracting(AgentSetup.Server::name)
        .doesNotContain("icm")
        .contains("context7");
    assertThat(setup.gets(Target.LOTUS).servers())
        .extracting(AgentSetup.Server::name)
        .doesNotContain("icm");
    assertThat(setup.gets(Target.CODEX).commands()).isEmpty();
    app.send(new SetupView.Flip(Item.mcp("icm"), Target.LOTUS, true, false)).settle();
    assertThat(app.state().harness().layout().chat().setup(root).gets(Target.LOTUS).servers())
        .extracting(AgentSetup.Server::name)
        .contains("icm");
  }

  /**
   * Claude Code's servers that wait for a sign-in show with a button; signing in opens the page and
   * the server stands connected afterwards (ADR 0104).
   */
  @Test
  void claudeCodesServersThatWaitForASignInHaveAButton() {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    assertThat(app.dump())
        .contains("2 of Claude Code's MCP servers wait")
        .contains("text \"Sign in to context7\"")
        .contains("text \"Sign in to claude.ai Gmail\"");
    app.send(new McpSignIns.SignIn(root, "context7")).settle();
    var signIns = app.state().harness().layout().chat().signIns();
    assertThat(signIns.waiting(root))
        .containsExactly(new McpStatus("claude.ai Gmail", McpStatus.State.NEEDS_AUTH, ""));
    assertThat(signIns.busy()).isEmpty();
    assertThat(app.dump())
        .contains("Signed in to context7")
        .contains("One of Claude Code's MCP servers waits")
        .doesNotContain("text \"Sign in to context7\"");
  }

  /**
   * Before Claude Code said anything about the folder (it never ran there, or is not installed),
   * the page says so and offers a check; it does not say that nothing needs a sign-in.
   */
  @Test
  void aFolderClaudeCodeSaidNothingAboutIsNotCalledSignedIn() {
    port.said = false;
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    assertThat(app.state().harness().layout().chat().signIns().knows(root)).isFalse();
    assertThat(app.dump())
        .contains("has not said yet")
        .contains("text \"Check sign-ins\"")
        .doesNotContain("needs no sign-in");
  }

  /**
   * What Claude Code last said, read while a check runs, leaves the check running; only the check's
   * own answer ends it.
   */
  @Test
  void onlyACheckEndsTheCheck() {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    var checking = McpSignIns.update(app.state(), new McpSignIns.Check(root), env).state();
    var read =
        McpSignIns.update(
                checking,
                new McpSignIns.Seen(root, Result.ok(Optional.of(port.servers())), false),
                env)
            .state();
    assertThat(read.harness().layout().chat().signIns().checking()).contains(root);
    var nothing =
        McpSignIns.update(
                checking, new McpSignIns.Seen(root, Result.ok(Optional.empty()), false), env)
            .state();
    assertThat(nothing).isEqualTo(checking);
    var answered =
        McpSignIns.update(
                read, new McpSignIns.Seen(root, Result.ok(Optional.of(List.of())), true), env)
            .state();
    assertThat(answered.harness().layout().chat().signIns().checking()).isEmpty();
    assertThat(answered.harness().layout().chat().signIns().waiting(root)).isEmpty();
  }

  /**
   * A sign-in under way shows Cancel; Cancel asks Claude Code to stop, and the sign-in's failure
   * that follows ends it without a notice.
   */
  @Test
  void aSignInCanBeCancelled() {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    var at = new McpSignIns.At(root, "context7");
    var running =
        McpSignIns.update(app.state(), new McpSignIns.SignIn(root, "context7"), env).state();
    assertThat(running.harness().layout().chat().signIns().busy()).containsExactly(at);
    var cancel = McpSignIns.update(running, new McpSignIns.Cancel(root, "context7"), env);
    assertThat(cancel.state().harness().layout().chat().signIns().cancelled()).containsExactly(at);
    var ended =
        McpSignIns.update(
                cancel.state(),
                new McpSignIns.SignedIn(root, "context7", Result.ok(Optional.empty()), true),
                env)
            .state();
    assertThat(ended.harness().layout().chat().signIns().busy()).isEmpty();
    assertThat(ended.harness().layout().chat().signIns().cancelled()).isEmpty();
    assertThat(ended.toasts()).isEqualTo(cancel.state().toasts());
  }

  /**
   * A sign-in Lotuspad stopped without the user's Cancel (signing out of Claude Code closes it)
   * ends like a cancel: no error.
   */
  @Test
  void aSignInStoppedBySigningOutShowsNoError() {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    var running =
        McpSignIns.update(app.state(), new McpSignIns.SignIn(root, "context7"), env).state();
    var ended =
        McpSignIns.update(
                running,
                new McpSignIns.SignedIn(root, "context7", Result.ok(Optional.empty()), true),
                env)
            .state();
    assertThat(ended.harness().layout().chat().signIns().busy()).isEmpty();
    assertThat(ended.toasts()).isEqualTo(running.toasts());
  }

  /** The notice after a sign-in that did not finish, for {@code server}. */
  private Toasts.Toast unfinished(String server, Result<Optional<McpStatus>> now, boolean listed) {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    var running = McpSignIns.update(app.state(), new McpSignIns.SignIn(root, server), env).state();
    return McpSignIns.update(running, new McpSignIns.SignedIn(root, server, now, listed), env)
        .state()
        .toasts()
        .shown()
        .getLast();
  }

  /**
   * {@code claude mcp login} in a terminal is offered only for a plain name Claude Code's own
   * settings have; otherwise the notice says why and has no button.
   */
  @Test
  void theTerminalIsOfferedOnlyForAPlainNameClaudeCodeItselfHas() {
    var waits = Result.ok(Optional.of(new McpStatus("context7", McpStatus.State.NEEDS_AUTH, "")));
    assertThat(unfinished("context7", waits, true).action()).isPresent();
    var lotusOnly = unfinished("context7", waits, false);
    assertThat(lotusOnly.action()).isEmpty();
    assertThat(lotusOnly.message()).contains("set up in Lotuspad alone");
    Result<Optional<McpStatus>> refused = Result.err("Server not found");
    assertThat(unfinished("context7", refused, true).action()).isPresent();
    assertThat(unfinished("context7", refused, false).action()).isEmpty();
    for (var hostile : List.of("x\n./pwn.sh", "a\"&calc&\"", "--help", "a;b", "a%PATH%")) {
      var told =
          unfinished(
              hostile,
              Result.ok(Optional.of(new McpStatus(hostile, McpStatus.State.NEEDS_AUTH, ""))),
              true);
      assertThat(told.action()).as(hostile).isEmpty();
      assertThat(told.message()).as(hostile).contains("characters a shell acts on");
      var failed = unfinished(hostile, refused, true);
      assertThat(failed.action()).as(hostile).isEmpty();
    }
  }

  /**
   * A sign-in that ends reads again how the servers stand in every other folder Claude Code spoke
   * of, where a user's server it reached now stands signed in too.
   */
  @Test
  void aSignInReadsTheOtherFoldersAgain() {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    var other = Path.of("/elsewhere");
    app.send(new McpSignIns.Seen(other, Result.ok(Optional.of(port.servers())), false)).settle();
    assertThat(app.state().harness().layout().chat().signIns().waiting(other))
        .extracting(McpStatus::server)
        .contains("context7");
    app.send(new McpSignIns.SignIn(root, "context7")).settle();
    assertThat(app.state().harness().layout().chat().signIns().waiting(other))
        .extracting(McpStatus::server)
        .doesNotContain("context7");
  }

  /** The sign-in row shows Cancel while it runs, and Cancel reaches Claude Code. */
  @Test
  void theSignInRowHasCancel() {
    var app = start(Theme.light(), Size.of(1300, 900), TextMeasurer.monospace());
    var running =
        McpSignIns.update(app.state(), new McpSignIns.SignIn(root, "context7"), env).state();
    var signIns = running.harness().layout().chat().signIns();
    Kit<Pad.Msg> k = Kit.of(Theme.light());
    var view = k.ui().column(SetupView.claude(k, root, signIns)).width(900);
    var dump = TreeDump.of(Layout.measure(view, Size.of(900, 400), TextMeasurer.monospace()));
    assertThat(dump).contains("Signing in to context7").contains("text \"Cancel\"");
    var cancel = McpSignIns.update(running, new McpSignIns.Cancel(root, "context7"), env);
    assertThat(cancel.cmd()).isNotEqualTo(Cmd.none());
    var cancelled = cancel.state().harness().layout().chat().signIns();
    var after =
        TreeDump.of(
            Layout.measure(
                k.ui().column(SetupView.claude(k, root, cancelled)).width(900),
                Size.of(900, 400),
                TextMeasurer.monospace()));
    assertThat(after)
        .contains("Cancelling the sign-in to context7")
        .doesNotContain("text \"Cancel\"");
  }

  @Test
  void drawsThePageWhenAskedTo() throws IOException {
    var dir = System.getenv("LOTUS_SHOTS");
    if (dir == null || dir.isBlank()) {
      return;
    }
    var out = Files.createDirectories(Path.of(dir));
    for (var theme : List.of(Theme.light(), Theme.dark())) {
      try (var text = SkiaText.of(theme.fonts().sans())) {
        for (var scope : List.of(false, true)) {
          var app = start(theme, Size.of(1280, 800), text, true);
          if (scope) {
            app.send(new SetupView.Flip(Item.skill("review"), Target.CODEX, false, true))
                .send(new SetupView.Scope(true))
                .settle();
          }
          var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
          var name =
              "setup-"
                  + (scope ? "project" : "global")
                  + (theme.darkMode() ? "-dark" : "")
                  + ".png";
          Files.write(out.resolve(name), Snapshot.png(app.overlay(), text, options));
        }
      }
    }
  }
}
