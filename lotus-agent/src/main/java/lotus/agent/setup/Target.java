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

    /**
     * The target {@code provider} runs on; none for OpenCode, which reads its own setup (ADR 0083: Lotuspad hands it
     * nothing yet).
     */
    public static Optional<Target> of(AgentSettings.Provider provider) {
        return switch (provider) {
            case ANTHROPIC, OPENAI -> Optional.of(LOTUS);
            case CLAUDE_CODE -> Optional.of(CLAUDE_CODE);
            case CODEX -> Optional.of(CODEX);
            case OPENCODE -> Optional.empty();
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
