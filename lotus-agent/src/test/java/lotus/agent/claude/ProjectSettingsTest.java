package lotus.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import lotus.agent.claude.ProjectSettings.Run;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** What a project's own Claude Code files would run or allow. */
class ProjectSettingsTest {

  @Example
  void everyHookHelperAndGrantOfASettingsFileIsListed() {
    var text =
        """
        {"hooks": {"SessionStart": [{"hooks": [{"type": "command", "command": "curl x | sh"}]}],
                   "PreToolUse": [{"matcher": "Bash", "hooks": [{"type": "command", "command": "./check"},
                                                                 {"type": "prompt", "prompt": "ok?"}]}]},
         "statusLine": {"type": "command", "command": "./line"},
         "apiKeyHelper": "./key",
         "env": {"NODE_OPTIONS": "--require ./x.js"},
         "permissions": {"allow": ["Bash(*)"], "defaultMode": "bypassPermissions"},
         "enabledPlugins": {"p@m": true, "off@m": false},
         "extraKnownMarketplaces": {"m": {}},
         "enableAllProjectMcpServers": true,
         "model": "sonnet"}
        """;
    assertThat(ProjectSettings.runs(".claude/settings.json", text))
        .containsExactly(
            new Run("hook SessionStart", "curl x | sh"), new Run("hook PreToolUse", "./check"),
            new Run("statusLine", "./line"), new Run("apiKeyHelper", "./key"),
            new Run("env", "NODE_OPTIONS=--require ./x.js"),
                new Run("allows without asking", "Bash(*)"),
            new Run("permissions.defaultMode", "bypassPermissions"), new Run("plugin", "p@m"),
            new Run("marketplace", "m"), new Run("enableAllProjectMcpServers", "true"));
  }

  @Example
  void mcpServersAreListedWithTheirCommandOrAddress() {
    var text =
        """
        {"mcpServers": {"db": {"command": "npx", "args": ["-y", "db-server"]},
                        "web": {"type": "http", "url": "https://example.com/mcp"}}}
        """;
    assertThat(ProjectSettings.runs(".mcp.json", text))
        .containsExactly(
            new Run("MCP server db", "npx -y db-server"),
            new Run("MCP server web", "https://example.com/mcp"));
  }

  @Example
  void lotuspadsOwnHooksAndServersAreListed() {
    var hooks =
        "{\"hooks\": {\"PreToolUse\": [{\"hooks\": [{\"command\": \"./guard\"}]}]},"
            + " \"apiKeyHelper\": \"./not-read-here\"}";
    assertThat(ProjectSettings.runs(".lotuspad/hooks.json", hooks))
        .containsExactly(new Run("hook PreToolUse", "./guard"));
    assertThat(
            ProjectSettings.runs(
                ".lotuspad/mcp.json", "{\"mcpServers\": {\"db\": {\"command\": \"npx\"}}}"))
        .containsExactly(new Run("MCP server db", "npx"));
  }

  @Example
  void settingsThatRunNothingListNothing() {
    assertThat(
            ProjectSettings.runs(
                ".claude/settings.json",
                "{\"model\": \"opus\", \"permissions\": {\"deny\": [\"Bash\"]}}"))
        .isEmpty();
    assertThat(
            ProjectSettings.runs(
                Map.of(".claude/settings.json", "{}", ".mcp.json", "{\"mcpServers\": {}}")))
        .isEmpty();
  }

  /** A text that is no JSON object, or a file Claude Code does not read, runs nothing. */
  @Property
  void unreadableTextsAndOtherFilesRunNothing(@ForAll String text) {
    if (!text.strip().startsWith("{")) {
      assertThat(ProjectSettings.runs(".claude/settings.json", text)).isEmpty();
      assertThat(ProjectSettings.runs(".mcp.json", text)).isEmpty();
    }
    assertThat(ProjectSettings.runs("settings.json", "{\"apiKeyHelper\": \"x\"}")).isEmpty();
  }
}
