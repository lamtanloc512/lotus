package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.McpServers;
import org.junit.jupiter.api.Test;

/** Claude Code's files read as Lotuspad needs them. */
class ClaudeFilesTest {

  @Test
  void pluginsAreOnAsSettingsSay() {
    var installed =
        """
        {"version": 2, "plugins": {
          "a@m": [{"scope": "project", "installPath": "/p/a-project"}, {"scope": "user", "installPath": "/p/a", "version": "1"}],
          "b@m": [{"scope": "user", "installPath": "/p/b"}],
          "c@m": [{"scope": "user"}]}}
        """;
    var plugins =
        ClaudeFiles.plugins(installed, "{\"enabledPlugins\": {\"a@m\": true, \"b@m\": false}}");
    assertThat(plugins)
        .containsExactly(
            new ClaudeFiles.Plugin("a@m", Path.of("/p/a"), "1", true),
            new ClaudeFiles.Plugin("b@m", Path.of("/p/b"), "", false));
    assertThat(plugins.getFirst().name()).isEqualTo("a");
    assertThat(plugins.getFirst().market()).isEqualTo("m");
  }

  @Test
  void settingsLoseOnlyWhatLotuspadDecides() {
    var out =
        ClaudeFiles.settings(
                "{\"hooks\": {}, \"enabledPlugins\": {\"a@m\": true}, \"extraKnownMarketplaces\":"
                    + " {}, \"env\": {\"A\": \"1\"}}")
            .orElseThrow();
    assertThat(out)
        .contains("hooks")
        .contains("env")
        .doesNotContain("enabledPlugins")
        .doesNotContain("extraKnown");
    assertThat(ClaudeFiles.settings("nope")).isEmpty();
  }

  @Test
  void importsAreFollowedOutsideCode() {
    var files =
        Map.of(
            Path.of("/h/.claude/RTK.md"),
            "Use rtk. @more.md",
            Path.of("/h/.claude/more.md"),
            "More.",
            Path.of("/h/x.md"),
            "Home.");
    var text = "# Me\n@RTK.md\nmail a@b.c\n@~/x.md and @missing.md\n```\n@RTK.md\n```";
    var out =
        ClaudeFiles.memory(
            text, Path.of("/h/.claude"), Path.of("/h"), p -> Optional.ofNullable(files.get(p)));
    assertThat(out)
        .isEqualTo("# Me\nUse rtk. More.\nmail a@b.c\nHome. and @missing.md\n```\n@RTK.md\n```");
  }

  @Test
  void importsStopAtADepth() {
    var out = ClaudeFiles.memory("@a.md", Path.of("/d"), Path.of("/h"), p -> Optional.of("@a.md"));
    assertThat(out).isEqualTo("@a.md");
  }

  @Test
  void serversComeFromTheUsersFile() {
    var read =
        ClaudeFiles.servers(
            "{\"mcpServers\": {\"ctx\": {\"type\": \"http\", \"url\": \"https://c\"},"
                + " \"icm\": {\"command\": \"icm\", \"args\": [\"serve\"]}}, \"projects\": {}}");
    assertThat(read.servers()).extracting(McpServers.Server::name).containsExactly("ctx", "icm");
  }

  @Test
  void claudeCodesOwnSettingsListTheUsersTheProjectsAndItsPluginsServers() {
    var root = Path.of("/work/app");
    var claudeJson =
        """
        {"mcpServers": {"linear": {"type": "http", "url": "https://mcp.linear.app/mcp"}},
         "projects": {"/work/app": {"mcpServers": {"sentry": {"type": "http", "url": "https://s"}}},
                      "/work/other": {"mcpServers": {"notion": {"type": "http", "url": "https://n"}}}}}
        """;
    var projectMcp = "{\"mcpServers\": {\"docs\": {\"command\": \"docs-mcp\"}}}";
    var plugins =
        List.of(
            new ClaudeFiles.Plugin("figma@official", Path.of("/p/figma"), "1", true),
            new ClaudeFiles.Plugin("stripe@official", Path.of("/p/stripe"), "1", false));
    for (var listed : List.of("linear", "sentry", "docs", "plugin:figma:figma")) {
      assertThat(ClaudeFiles.lists(listed, claudeJson, root, projectMcp, plugins))
          .as(listed)
          .isTrue();
    }
    for (var unlisted : List.of("notion", "lotus-only", "plugin:stripe:stripe", "x\n./pwn.sh")) {
      assertThat(ClaudeFiles.lists(unlisted, claudeJson, root, projectMcp, plugins))
          .as(unlisted)
          .isFalse();
    }
    assertThat(ClaudeFiles.lists("linear", "", root, "", List.of())).isFalse();
    assertThat(ClaudeFiles.lists("linear", "not json", root, "[]", List.of())).isFalse();
  }
}
