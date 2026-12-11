package lotus.studio.domain.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.opencode.OpenCode;
import lotus.agent.scope.AgentSettings;

/**
 * What the AI page knows of one provider: whether its program is on this machine (always for the
 * services reached over HTTPS), the account it is signed in with as it says so, and the key kept
 * for it, masked, and the models it offers. Value type.
 *
 * @param provider whom it is about
 * @param installed whether the provider can run here
 * @param account the account's state in the provider's words, or {@code ""} for none to tell
 * @param key the kept key with all but its ends hidden, or {@code ""} when none is kept
 * @param models the models the provider offers, by the name a run is given, as it listed them;
 *     empty when it could not be asked
 */
public record Access(
    AgentSettings.Provider provider,
    boolean installed,
    String account,
    String key,
    List<String> models) {

  public Access {
    Objects.requireNonNull(provider, "provider");
    Objects.requireNonNull(account, "account");
    Objects.requireNonNull(key, "key");
    models = List.copyOf(models);
  }

  /** As told with no list of models. */
  public Access(AgentSettings.Provider provider, boolean installed, String account, String key) {
    this(provider, installed, account, key, List.of());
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
   * OpenCode's gives it a provider's own key; its own account signs in through its server.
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

  /**
   * The models the page suggests for {@code p} while it has no list of its own to show: a service
   * reached by a key before one is kept, a command line not yet asked. Its newest models for
   * Anthropic and OpenAI, Claude Code's aliases; none for Codex and OpenCode, whose names depend on
   * the account.
   */
  public static List<String> suggested(AgentSettings.Provider p) {
    return switch (p) {
      case ANTHROPIC -> List.of("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5");
      case OPENAI -> List.of("gpt-5", "gpt-5-mini");
      case CLAUDE_CODE -> ClaudeCode.ALIASES;
      case CODEX, OPENCODE -> List.of();
    };
  }

  /**
   * The models the page offers as buttons: the first {@code most} of {@code models} in their order,
   * with {@code current} kept among them when the provider lists it. Laws: never more than {@code
   * most} (when {@code most} is at least one); every one offered is listed; the current model, when
   * listed, is offered.
   */
  public static List<String> offered(List<String> models, String current, int most) {
    if (most < 1) {
      return List.of();
    }
    var out = new ArrayList<>(models.stream().limit(most).toList());
    if (models.contains(current) && !out.contains(current)) {
      out.set(out.size() - 1, current);
    }
    return List.copyOf(out);
  }
}
