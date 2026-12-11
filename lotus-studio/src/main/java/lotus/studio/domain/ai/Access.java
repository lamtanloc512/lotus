package lotus.studio.domain.ai;

import java.util.Objects;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.opencode.OpenCode;
import lotus.agent.scope.AgentSettings;

/**
 * What the AI page knows of one provider: whether its program is on this machine (always for the
 * services reached over HTTPS), the account it is signed in with as it says so, and the key kept
 * for it, masked. Value type.
 *
 * @param provider whom it is about
 * @param installed whether the provider can run here
 * @param account the account's state in the provider's words, or {@code ""} for none to tell
 * @param key the kept key with all but its ends hidden, or {@code ""} when none is kept
 */
public record Access(
    AgentSettings.Provider provider, boolean installed, String account, String key) {

  public Access {
    Objects.requireNonNull(provider, "provider");
    Objects.requireNonNull(account, "account");
    Objects.requireNonNull(key, "key");
  }

  /** Whether {@code p} runs on a command line this machine must have, rather than a key. */
  public static boolean commandLine(AgentSettings.Provider p) {
    return switch (p) {
      case CLAUDE_CODE, CODEX, OPENCODE -> true;
      case ANTHROPIC, OPENAI -> false;
    };
  }

  /**
   * {@code key} as the page shows a kept key: its first four and last four characters, the rest
   * hidden; a short key is hidden whole. Never longer than the key, never the key itself when it is
   * longer than eight characters.
   */
  public static String masked(String key) {
    var k = key.strip();
    if (k.isEmpty()) {
      return "";
    }
    if (k.length() <= 8) {
      return "•".repeat(k.length());
    }
    return k.substring(0, 4) + "…" + k.substring(k.length() - 4);
  }

  /**
   * The line a terminal runs to sign {@code p} in, or {@code ""} for a provider reached by a key.
   */
  public static String signIn(AgentSettings.Provider p) {
    return switch (p) {
      case CLAUDE_CODE -> "claude auth login";
      case CODEX -> "codex login";
      case OPENCODE -> "opencode auth login";
      case ANTHROPIC, OPENAI -> "";
    };
  }

  /**
   * The line a terminal runs to install {@code p}'s program on this platform, or {@code ""} for a
   * provider reached by a key.
   */
  public static String install(AgentSettings.Provider p) {
    return switch (p) {
      case CLAUDE_CODE -> ClaudeCode.INSTALL;
      case CODEX -> Codex.INSTALL;
      case OPENCODE -> OpenCode.INSTALL;
      case ANTHROPIC, OPENAI -> "";
    };
  }

  /** {@code p}'s name as people write it. */
  public static String name(AgentSettings.Provider p) {
    return switch (p) {
      case ANTHROPIC -> "Anthropic";
      case OPENAI -> "OpenAI";
      case CLAUDE_CODE -> "Claude Code";
      case CODEX -> "Codex";
      case OPENCODE -> "OpenCode";
    };
  }
}
