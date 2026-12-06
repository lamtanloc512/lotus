package lotus.agent.setup;

import java.util.Optional;
import lotus.agent.scope.AgentSettings;

/**
 * What runs the agent, as far as its setup goes: Lotuspad's own harness, Claude Code, or Codex. Each gets the items
 * switched on for it ({@link Effective}). A value.
 */
public enum Target {
    /** Lotuspad's own harness, for the Anthropic and OpenAI providers. */
    LOTUS("lotus", "Lotuspad"),
    /** Anthropic's Claude Code command line. */
    CLAUDE_CODE("claude_code", "Claude Code"),
    /** OpenAI's Codex command line. */
    CODEX("codex", "Codex");

    private final String key;
    private final String title;

    Target(String key, String title) {
        this.key = key;
        this.title = title;
    }

    /** Its name in {@code setup.json}. */
    public String key() {
        return key;
    }

    /** Its name as the page shows it. */
    public String title() {
        return title;
    }

    /** The target {@code provider} runs on. */
    public static Target of(AgentSettings.Provider provider) {
        return switch (provider) {
            case ANTHROPIC, OPENAI -> LOTUS;
            case CLAUDE_CODE -> CLAUDE_CODE;
            case CODEX -> CODEX;
        };
    }

    /** The target named {@code key} in {@code setup.json}. */
    public static Optional<Target> named(String key) {
        for (var t : values()) {
            if (t.key.equals(key)) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }
}
