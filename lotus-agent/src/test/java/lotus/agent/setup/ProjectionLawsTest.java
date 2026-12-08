package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.McpServers;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** What a target is handed reads back as the set, and the folder's key follows the files alone. */
class ProjectionLawsTest {

  @Provide
  Arbitrary<List<Effective.Entry>> inventory() {
    return Gen.inventory();
  }

  @Provide
  Arbitrary<List<McpServers.Server>> servers() {
    return Gen.codexServers();
  }

  private static List<Effective.Entry> entries(List<McpServers.Server> servers) {
    return servers.stream()
        .map(s ->
            new Effective.Entry(
                Item.mcp(s.name()), Origin.LOTUS, "", new Effective.Payload.Server(s)))
        .toList();
  }

  @Property(tries = 300)
  void claudeCodesServersReadBack(
      @ForAll("servers") List<McpServers.Server> servers, @ForAll boolean trusted) {
    var files =
        Projection.claude(
            new Projection.Claude(entries(servers), Path.of("/w"), trusted, Optional.empty(), ""));
    var text = ((Projection.File.Text) files.files().get("mcp.json")).text();
    assertThat(McpServers.parse(text).servers()).isEqualTo(servers);
  }

  @Property(tries = 300)
  void codexsServersReadBackForwarded(@ForAll("servers") List<McpServers.Server> servers) {
    var files =
        Projection.codex(
            new Projection.Codex(entries(servers), "model = \"m\"\n", Map.of(), Map.of()));
    var text = ((Projection.File.Text) files.files().get("config.toml")).text();
    assertThat(CodexToml.servers(text).servers())
        .isEqualTo(servers.stream().map(Projection::forwarded).toList());
    assertThat(text).startsWith("model = \"m\"\n");
  }

  @Property(tries = 200)
  void theKeyFollowsTheFiles(@ForAll("inventory") List<Effective.Entry> inventory) {
    var a =
        Projection.claude(
            new Projection.Claude(inventory, Path.of("/w"), false, Optional.of("{}"), "m"));
    var b =
        Projection.claude(
            new Projection.Claude(
                List.copyOf(inventory), Path.of("/w"), false, Optional.of("{}"), "m"));
    assertThat(a.key()).isEqualTo(b.key());
    var c =
        Projection.claude(
            new Projection.Claude(inventory, Path.of("/w"), false, Optional.of("{}"), "other"));
    assertThat(c.key()).isNotEqualTo(a.key());
  }

  /**
   * Claude Code names a plugin's servers by the plugin's name alone, so one name is linked once.
   */
  @Example
  void aPluginFromTwoMarketplacesIsLinkedOnce() {
    var first =
        new Effective.Entry(
            Item.plugin("acme@one"),
            Origin.CLAUDE_CODE,
            "",
            new Effective.Payload.Folder(Path.of("/p/one/acme")));
    var second =
        new Effective.Entry(
            Item.plugin("acme@two"),
            Origin.CODEX,
            "",
            new Effective.Payload.Folder(Path.of("/p/two/acme")));
    var files =
        Projection.claude(
            new Projection.Claude(
                List.of(first, second), Path.of("/w"), true, Optional.empty(), ""));
    assertThat(files.files()).containsKey("plugins/acme@one").doesNotContainKey("plugins/acme@two");
  }

  @Example
  void aTrustedProjectGetsBareNamesAndAnotherALotuspadPlugin() {
    var skill =
        new Effective.Entry(
            Item.skill("review"),
            Origin.LOTUS,
            "",
            new Effective.Payload.Folder(Path.of("/l/review")));
    var own =
        new Effective.Entry(
            Item.skill("mine"),
            Origin.PROJECT,
            "",
            new Effective.Payload.Folder(Path.of("/w/.claude/skills/mine")));
    var plugin =
        new Effective.Entry(
            Item.plugin("acme@m"),
            Origin.CLAUDE_CODE,
            "",
            new Effective.Payload.Folder(Path.of("/p/acme")));
    var part =
        new Effective.Entry(
            Item.skill("acme:x"),
            Origin.PLUGIN,
            "acme@m",
            new Effective.Payload.Folder(Path.of("/p/acme/skills/x")));
    var all = List.of(skill, own, plugin, part);
    var trusted =
        Projection.claude(new Projection.Claude(all, Path.of("/w"), true, Optional.empty(), ""));
    assertThat(trusted.files())
        .containsKeys("home/.claude/skills/review", "plugins/acme@m")
        .doesNotContainKeys("home/.claude/skills/mine", "plugins/lotuspad/skills/review");
    assertThat(Projection.claudeFlags(trusted, Path.of("/r"), true))
        .containsSequence("--setting-sources", "project,local")
        .containsSequence("--add-dir", "/r/home")
        .containsSequence("--plugin-dir", "/r/plugins");
    var not =
        Projection.claude(
            new Projection.Claude(all, Path.of("/w"), false, Optional.empty(), "be kind"));
    assertThat(not.files())
        .containsKeys(
            "plugins/lotuspad/skills/review",
            "plugins/lotuspad/skills/mine",
            "plugins/lotuspad/.claude-plugin/plugin.json",
            "memory.md")
        .doesNotContainKey("home/.claude/skills/review");
    assertThat(Projection.claudeFlags(not, Path.of("/r"), false))
        .containsSequence("--setting-sources", "")
        .containsSequence("--append-system-prompt-file", "/r/memory.md")
        .doesNotContain("--add-dir");
  }

  @Example
  void codexGetsLinksSkillsAndSubagents() {
    var skill =
        new Effective.Entry(
            Item.skill("acme:x"),
            Origin.PLUGIN,
            "acme@m",
            new Effective.Payload.Folder(Path.of("/p/acme/skills/x")));
    var agent =
        new Effective.Entry(
            Item.agent("helper"),
            Origin.LOTUS,
            "",
            new Effective.Payload.File(Path.of("/l/agents/helper.md")));
    var server =
        new Effective.Entry(
            Item.mcp("plugin:acme:db"),
            Origin.PLUGIN,
            "acme@m",
            new Effective.Payload.Server(
                new McpServers.Server(
                    "plugin:acme:db",
                    McpServers.Kind.STDIO,
                    "db",
                    List.of(),
                    Map.of(),
                    "",
                    Map.of())));
    var files =
        Projection.codex(
            new Projection.Codex(
                List.of(skill, agent, server),
                "[mcp_servers.old]\ncommand = \"x\"\n",
                Map.of(Path.of("/l/agents/helper.md"), "---\ndescription: Helps\n---\nHelp.\n"),
                Map.of("auth.json", Path.of("/c/auth.json"))));
    assertThat(files.files())
        .containsEntry("skills/acme-x", new Projection.File.Link(Path.of("/p/acme/skills/x")))
        .containsEntry("auth.json", new Projection.File.Link(Path.of("/c/auth.json")))
        .containsKey("agents/helper.toml");
    var config = ((Projection.File.Text) files.files().get("config.toml")).text();
    assertThat(CodexToml.servers(config).servers())
        .extracting(McpServers.Server::name)
        .containsExactly("plugin_acme_db");
    assertThat(
            CodexAgents.read(
                    "helper",
                    ((Projection.File.Text) files.files().get("agents/helper.toml")).text())
                .prompt())
        .isEqualTo("Help.");
  }
}
