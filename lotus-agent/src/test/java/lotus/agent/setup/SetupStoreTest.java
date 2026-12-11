package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.Hooks;
import lotus.agent.Lifecycle;
import lotus.agent.McpServers;
import lotus.agent.TempDirs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The import, the switches and the run folders on a disk laid out as Claude Code and Codex lay
 * theirs.
 */
class SetupStoreTest {

  private Path home;
  private Path settings;
  private Path codex;
  private Path project;
  private SetupStore store;

  @BeforeEach
  void lay() throws IOException {
    home = Files.createTempDirectory("setup-home");
    settings = home.resolve(".lotuspad");
    codex = home.resolve(".codex");
    project = Files.createDirectories(home.resolve("work"));
    write(
        home.resolve(".claude.json"),
        "{\"mcpServers\": {\"ctx\": {\"type\": \"http\", \"url\": \"https://c\"}}}");
    write(
        home.resolve(".claude/skills/review/SKILL.md"),
        "---\nname: review\ndescription: Reviews\n---\nBody\n");
    write(home.resolve(".claude/commands/fix.md"), "Fix $ARGUMENTS\n");
    write(
        home.resolve(".claude/agents/helper.md"),
        "---\nname: helper\ndescription: Helps\n---\nHelp.\n");
    write(
        home.resolve(".claude/settings.json"),
        "{\"enabledPlugins\": {\"acme@m\": false}, \"env\": {\"A\": \"1\"},"
            + " \"hooks\": {\"PreToolUse\": [{\"matcher\": \"Bash\", \"hooks\":"
            + " [{\"type\": \"command\", \"command\": \"./guard\", \"timeout\": 5},"
            + " {\"type\": \"prompt\", \"prompt\": \"is it safe?\"}]}]}}");
    write(home.resolve(".claude/CLAUDE.md"), "Be brief. @RULES.md\n");
    write(home.resolve(".claude/RULES.md"), "No emojis.");
    var plugin = home.resolve(".claude/plugins/cache/m/acme/1");
    write(plugin.resolve(".claude-plugin/plugin.json"), "{\"name\": \"acme\", \"version\": \"1\"}");
    write(plugin.resolve("skills/x/SKILL.md"), "---\nname: x\ndescription: X\n---\n");
    write(
        home.resolve(".claude/plugins/installed_plugins.json"),
        "{\"plugins\": {\"acme@m\": [{\"scope\": \"user\","
            + " \"installPath\": \""
            + plugin
            + "\", \"version\": \"1\"}]}}");
    write(
        codex.resolve("config.toml"),
        "model = \"gpt-6\"\n[mcp_servers.icm]\ncommand = \"icm\"\nenabled = false\n"
            + "[mcp_servers.ctx]\nurl = \"https://other\"\n");
    write(
        codex.resolve("skills/review/SKILL.md"), "---\nname: review\ndescription: Codex's\n---\n");
    write(codex.resolve("skills/plan/SKILL.md"), "---\nname: plan\ndescription: Plans\n---\n");
    write(codex.resolve("skills/.system/x/SKILL.md"), "---\nname: sys\n---\n");
    write(
        codex.resolve("agents/worker.toml"),
        "name = \"worker\"\n"
            + "description = \"Works\"\n"
            + "developer_instructions = \"\"\"\n"
            + "Work.\n"
            + "\"\"\"\n");
    write(codex.resolve("auth.json"), "{\"token\": \"t\"}");
    Files.createDirectories(codex.resolve("sessions"));
    store = new SetupStore(settings, home, codex);
  }

  @AfterEach
  void clean() {
    TempDirs.delete(home);
  }

  private static void write(Path file, String text) throws IOException {
    Files.createDirectories(file.getParent());
    Files.writeString(file, text);
  }

  @Test
  void aPreviewSaysWhatAnImportWouldCopyAndChangesNothing() throws IOException {
    var plan = new Importer(store).preview();

    assertThat(plan.copy().stream().map(f -> f.source()))
        .contains("claude:skill:review", "codex:mcp:icm")
        .doesNotContain("codex:skill:review");
    assertThat(settings.resolve("skills/review/SKILL.md")).doesNotExist();
    assertThat(settings.resolve(Ledger.FILE)).doesNotExist();
    assertThat(new Importer(store).preview().copy()).isEqualTo(plan.copy());

    var ran = new Importer(store).run();
    assertThat(ran.copied()).isEqualTo(plan.copy().stream().map(f -> f.source()).toList());
    assertThat(new Importer(store).preview().copy()).isEmpty();
  }

  @Test
  void importsOnceAndNeverBringsBackWhatWasDeleted() throws IOException {
    var first = new Importer(store).run();
    assertThat(first.problems()).isEmpty();
    assertThat(first.copied())
        .contains(
            "claude:mcp:ctx",
            "claude:skill:review",
            "claude:command:fix",
            "claude:agent:helper",
            "claude:plugin:acme@m",
            "codex:mcp:icm",
            "codex:skill:plan",
            "codex:agent:worker")
        .doesNotContain("codex:skill:review", "codex:mcp:ctx");
    assertThat(settings.resolve("skills/review/SKILL.md")).exists();
    assertThat(settings.resolve("skills/.system")).doesNotExist();
    assertThat(store.switches(Optional.empty()).on(Item.mcp("icm"), Target.CODEX)).isFalse();
    assertThat(new Importer(store).run().copied()).isEmpty();

    TempDirs.delete(settings.resolve("skills/plan"));
    assertThat(new Importer(store).run().copied()).isEmpty();
    assertThat(settings.resolve("skills/plan")).doesNotExist();

    var snapshot = store.read(project, false);
    var plugin =
        snapshot.inventory().stream()
            .filter(e -> e.item().equals(Item.plugin("acme@m")))
            .findFirst()
            .orElseThrow();
    assertThat(plugin.origin()).isEqualTo(Origin.CLAUDE_CODE);
    assertThat(snapshot.effective(Target.CLAUDE_CODE))
        .noneMatch(e -> e.plugin().equals("acme@m") || e.item().equals(Item.plugin("acme@m")));
    assertThat(snapshot.inventory())
        .anyMatch(e -> e.item().equals(Item.skill("acme:x")) && e.plugin().equals("acme@m"));
  }

  private static final Lifecycle.Command GUARD =
      new Lifecycle.Command(Lifecycle.Event.PRE_TOOL_USE, "Bash", "./guard", 5);

  @Test
  void claudeCodesHooksComeInForLotuspadsAgentAndATrustedProjectAddsItsOwn() throws IOException {
    var result = new Importer(store).run();
    assertThat(result.copied()).contains("claude:hook:" + GUARD.name());
    assertThat(Lifecycle.parse(Files.readString(settings.resolve(Hooks.FILE))).commands())
        .containsExactly(GUARD);
    write(
        project.resolve(".claude/settings.local.json"),
        "{\"hooks\": {\"Stop\": [{\"hooks\": [{\"type\": \"command\", \"command\":"
            + " \"./done\"}]}]}}");
    var done = new Lifecycle.Command(Lifecycle.Event.STOP, "", "./done", 0);
    assertThat(hooks(store.read(project, true).effective(Target.LOTUS)))
        .containsExactly(GUARD, done);
    assertThat(hooks(store.read(project, false).effective(Target.LOTUS))).containsExactly(GUARD);
  }

  @Test
  void aHookSwitchedOffForClaudeCodeLeavesItsSettingsAndTheRestStays() throws IOException {
    new Importer(store).run();
    var snapshot = store.read(project, false);
    var settingsText = Files.readString(home.resolve(".claude/settings.json"));
    assertThat(SetupStore.claudeHooks(Optional.of(settingsText), snapshot)).contains(settingsText);
    store.set(
        Optional.empty(), Item.hook(GUARD), Optional.of(Target.CLAUDE_CODE), Optional.of(false));
    var handed =
        SetupStore.claudeHooks(Optional.of(settingsText), store.read(project, false)).orElseThrow();
    assertThat(Lifecycle.parse(handed).commands()).isEmpty();
    assertThat(handed).contains("is it safe?", "enabledPlugins");
    assertThat(hooks(store.read(project, false).effective(Target.LOTUS))).containsExactly(GUARD);
  }

  @Test
  void aHookDeletedInClaudeCodeIsNotHandedBackAndTheImportStaysIdempotent() throws IOException {
    new Importer(store).run();
    var file = home.resolve(".claude/settings.json");
    var without = Lifecycle.edit(Files.readString(file), c -> true, List.of()).orElseThrow();
    Files.writeString(file, without);

    var handed = SetupStore.claudeHooks(Optional.of(without), store.read(project, false));
    assertThat(handed.map(t -> Lifecycle.parse(t).commands())).contains(List.of());
    assertThat(SetupStore.claudeHooks(handed, store.read(project, false))).isEqualTo(handed);
    assertThat(new Importer(store).run().copied()).isEmpty();
  }

  private static List<Lifecycle.Command> hooks(List<Effective.Entry> entries) {
    var out = new ArrayList<Lifecycle.Command>();
    for (var e : entries) {
      if (e.payload() instanceof Effective.Payload.Hook(var c)) {
        out.add(c);
      }
    }
    return out;
  }

  @Test
  void eachAgentGetsWhatItHadAndLotuspadGetsNothingImported() throws IOException {
    new Importer(store).run();
    var snapshot = store.read(project, false);
    assertThat(snapshot.effective(Target.CLAUDE_CODE))
        .anyMatch(e -> e.item().equals(Item.agent("helper")))
        .noneMatch(e -> e.item().equals(Item.skill("plan")));
    assertThat(snapshot.effective(Target.CODEX))
        .anyMatch(e -> e.item().equals(Item.skill("plan")))
        .noneMatch(e -> e.item().equals(Item.agent("helper")));
    assertThat(snapshot.effective(Target.LOTUS))
        .noneMatch(e ->
            e.item().kind() != Item.Kind.HOOK
                && (e.origin() == Origin.CLAUDE_CODE || e.origin() == Origin.CODEX));

    store.set(Optional.empty(), Item.skill("plan"), Optional.of(Target.LOTUS), Optional.of(true));
    assertThat(store.read(project, false).effective(Target.LOTUS))
        .anyMatch(e -> e.item().equals(Item.skill("plan")));
  }

  @Test
  void aProjectTurnsAGlobalItemOffForOneTarget() throws IOException {
    new Importer(store).run();
    store.set(
        Optional.of(project), Item.skill("review"), Optional.of(Target.CODEX), Optional.of(false));
    var snapshot = store.read(project, false);
    assertThat(snapshot.effective(Target.CODEX))
        .noneMatch(e -> e.item().equals(Item.skill("review")));
    assertThat(snapshot.effective(Target.CLAUDE_CODE))
        .anyMatch(e -> e.item().equals(Item.skill("review")));
    assertThat(store.read(home.resolve("elsewhere"), false).effective(Target.CODEX))
        .anyMatch(e -> e.item().equals(Item.skill("review")));
    store.set(
        Optional.of(project), Item.skill("review"), Optional.of(Target.CODEX), Optional.empty());
    assertThat(store.read(project, false).effective(Target.CODEX))
        .anyMatch(e -> e.item().equals(Item.skill("review")));
  }

  @Test
  void codexGetsAHomeOfItsOwnAndItsSignInStaysLinked() throws IOException {
    new Importer(store).run();
    var dir = store.codexHome(project, false);
    var config = Files.readString(dir.resolve("config.toml"));
    assertThat(config).startsWith("model = \"gpt-6\"");
    assertThat(CodexToml.servers(config).servers())
        .extracting(McpServers.Server::name)
        .containsExactly("ctx");
    assertThat(Files.isSymbolicLink(dir.resolve("auth.json"))).isTrue();
    assertThat(Files.isSymbolicLink(dir.resolve("skills/review"))).isTrue();
    assertThat(dir.resolve("agents/worker.toml")).exists();
    assertThat(dir.resolve("agents/helper.toml")).doesNotExist();
    assertThat(store.codexHome(project, false)).isEqualTo(dir);

    Files.delete(dir.resolve("auth.json"));
    Files.writeString(dir.resolve("auth.json"), "{\"token\": \"new\"}");
    Files.setLastModifiedTime(
        dir.resolve("auth.json"), FileTime.fromMillis(System.currentTimeMillis() + 10_000));
    store.heal(dir);
    assertThat(Files.isSymbolicLink(dir.resolve("auth.json"))).isTrue();
    assertThat(Files.readString(codex.resolve("auth.json"))).contains("new");
  }

  @Test
  void claudeCodeIsHandedItsFlagsAndFiles() throws IOException {
    new Importer(store).run();
    var flags = store.claude(project, false);
    assertThat(flags)
        .containsSequence("--setting-sources", "")
        .contains(
            "--strict-mcp-config", "--plugin-dir", "--settings", "--append-system-prompt-file");
    var folder = Path.of(flags.get(flags.indexOf("--mcp-config") + 1)).getParent();
    assertThat(Files.readString(folder.resolve("memory.md"))).contains("Be brief. No emojis.");
    assertThat(Files.readString(folder.resolve("settings.json")))
        .contains("env")
        .doesNotContain("enabledPlugins");
    assertThat(folder.resolve("plugins/lotuspad/skills/review/SKILL.md")).exists();
    assertThat(folder.resolve("plugins/acme@m"))
        .doesNotExist(); // off in Claude Code, so off when imported
    var trusted = store.claude(project, true);
    assertThat(trusted)
        .containsSequence("--setting-sources", "project,local")
        .contains("--add-dir");
  }
}
