package lotus.pad.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Item;
import lotus.agent.setup.Origin;
import org.junit.jupiter.api.Test;

/**
 * Who a sign-in to Claude Code's MCP server reaches (ADR 0104): the user's servers every folder, a
 * project's its own.
 */
class ScopeAgentsReachTest {

  static final Effective.Payload NONE = new Effective.Payload.File(Path.of("/none"));

  static Effective.Entry server(String name, Origin origin, String plugin) {
    return new Effective.Entry(Item.mcp(name), origin, plugin, NONE);
  }

  @Test
  void theUsersServersReachEveryFolderAndAProjectsItsOwn() {
    var inventory =
        List.of(
            new Effective.Entry(Item.skill("linear"), Origin.PROJECT, "", NONE),
            server("linear", Origin.CLAUDE_CODE, ""),
            server("mine", Origin.LOTUS, ""),
            server("figma", Origin.PLUGIN, "figma@official"),
            server("sentry", Origin.PROJECT, ""),
            server("notes", Origin.LOCAL, ""));
    assertThat(ScopeAgents.reach(inventory, "linear")).isEqualTo(ClaudeCode.Reach.USER);
    assertThat(ScopeAgents.reach(inventory, "mine")).isEqualTo(ClaudeCode.Reach.USER);
    assertThat(ScopeAgents.reach(inventory, "plugin:figma:figma")).isEqualTo(ClaudeCode.Reach.USER);
    assertThat(ScopeAgents.reach(inventory, "sentry")).isEqualTo(ClaudeCode.Reach.FOLDER);
    assertThat(ScopeAgents.reach(inventory, "notes")).isEqualTo(ClaudeCode.Reach.FOLDER);
    assertThat(ScopeAgents.reach(inventory, "figma")).isEqualTo(ClaudeCode.Reach.FOLDER);
    assertThat(ScopeAgents.reach(inventory, "unknown")).isEqualTo(ClaudeCode.Reach.FOLDER);
  }
}
