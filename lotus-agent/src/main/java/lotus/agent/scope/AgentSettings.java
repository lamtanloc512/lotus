package lotus.agent.scope;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/**
 * Which model the agent talks to: the provider, its API key, the model and an optional address (for
 * OpenAI-compatible services such as Ollama, DeepSeek or a proxy). Value type. Read from the environment
 * ({@code ANTHROPIC_API_KEY}, {@code OPENAI_API_KEY}) or {@code ~/.lotuspad/agent.properties}, which the app
 * writes when the user enters a key.
 *
 * @param provider who serves the model
 * @param apiKey   the key; empty when none is set yet
 * @param model    the model's name
 * @param baseUrl  the service's address, or {@code ""} for the provider's own
 * @param effort   how hard the model thinks before it answers
 * @param auth     how Lotuspad authenticates to Anthropic: the key, or the Console account {@code ant} signed in
 */
public record AgentSettings(Provider provider, String apiKey, String model, String baseUrl, Effort effort, Auth auth) {

    /**
     * How Lotuspad authenticates to Anthropic: with an API key, or with the Anthropic Console account that the
     * official {@code ant} command line signed in ({@code ant auth login}), billed to that account's API usage.
     */
    public enum Auth {
        /** The API key in these settings. */
        KEY,
        /** The Console account {@code ant auth login} signed in; a short-lived token is fetched per call. */
        CONSOLE
    }

    /**
     * How hard the model thinks: Claude's {@code output_config.effort} with adaptive thinking, or OpenAI's
     * reasoning effort.
     */
    public enum Effort {
        LOW("low", "low"), MEDIUM("medium", "medium"), HIGH("high", "high"), EXTRA("xhigh", "high");

        /** Claude's {@code output_config.effort}. */
        public final String claude;
        /** OpenAI's {@code reasoning_effort}. */
        public final String reasoning;

        Effort(String claude, String reasoning) {
            this.claude = claude;
            this.reasoning = reasoning;
        }

        /** What the picker calls it. */
        public String label() {
            return switch (this) {
                case LOW -> "Low";
                case MEDIUM -> "Medium";
                case HIGH -> "High";
                case EXTRA -> "Extra high";
            };
        }
    }

    /** At medium effort. */
    public AgentSettings(Provider provider, String apiKey, String model, String baseUrl) {
        this(provider, apiKey, model, baseUrl, Effort.MEDIUM);
    }

    /** With an API key. */
    public AgentSettings(Provider provider, String apiKey, String model, String baseUrl, Effort effort) {
        this(provider, apiKey, model, baseUrl, effort, Auth.KEY);
    }

    /** The Claude models offered in the composer, best first. */
    public static final java.util.List<String> CLAUDE_MODELS = java.util.List.of("claude-opus-5-5", "claude-sonnet-5-5",
            "claude-haiku-5-5");

    /** How many tokens the model can read at once. */
    public int contextWindow() {
        return switch (provider) {
            case ANTHROPIC -> 1_000_000;
            case CODEX -> 272_000;
            case OPENAI -> 128_000;
        };
    }

    /** These settings with {@code m} as the model. */
    public AgentSettings withModel(String m) {
        return new AgentSettings(provider, apiKey, m, baseUrl, effort, auth);
    }

    /** These settings at effort {@code e}. */
    public AgentSettings withEffort(Effort e) {
        return new AgentSettings(provider, apiKey, model, baseUrl, e, auth);
    }

    /** These settings authenticating with {@code a} (Claude only: other providers keep their key). */
    public AgentSettings withAuth(Auth a) {
        return new AgentSettings(provider, apiKey, model, baseUrl, effort, a);
    }

    /** Whether calls go out with the Console account {@code ant} signed in, not a key. */
    public boolean console() {
        return provider == Provider.ANTHROPIC && auth == Auth.CONSOLE;
    }

    /** Who serves the model. */
    public enum Provider {
        /** Anthropic's Claude. */
        ANTHROPIC,
        /** OpenAI, or any service that speaks its chat API. */
        OPENAI,
        /**
         * OpenAI's Codex command line, signed in by itself ({@code codex login}, with a ChatGPT account): it runs
         * the agent, so the model is Codex's and the key is not used.
         */
        CODEX
    }

    /** The model used when none is chosen. */
    public static final String DEFAULT_CLAUDE = "claude-sonnet-5-5";
    /** The default OpenAI model. */
    public static final String DEFAULT_OPENAI = "gpt-5";

    public AgentSettings {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(apiKey, "apiKey");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(baseUrl, "baseUrl");
        Objects.requireNonNull(effort, "effort");
        Objects.requireNonNull(auth, "auth");
    }

    /**
     * Whether a model is set up: a key, a local address (a local service may not need a key), or the Console
     * account (whether {@code ant} is still signed in shows when a call is made).
     */
    public boolean ready() {
        return console() || provider == Provider.CODEX || !apiKey.isBlank() || !baseUrl.isBlank();
    }

    /** These settings with {@code key}, which they then use. */
    public AgentSettings withKey(String key) {
        return new AgentSettings(provider, key.strip(), model, baseUrl, effort, Auth.KEY);
    }

    /** The file the app keeps the settings in. */
    public static Path file() {
        return Path.of(System.getProperty("user.home"), ".lotuspad", "agent.properties");
    }

    /** The settings from the file, then the environment; Claude with no key when nothing is set. */
    public static AgentSettings load() {
        var p = new Properties();
        try (var in = Files.newBufferedReader(file())) {
            p.load(in);
        } catch (IOException e) {
            // no file yet
        }
        var named = p.getProperty("provider", "").strip();
        var provider = "openai".equalsIgnoreCase(named) ? Provider.OPENAI
                : "codex".equalsIgnoreCase(named) ? Provider.CODEX : Provider.ANTHROPIC;
        var envKey = Optional.ofNullable(System.getenv(provider == Provider.OPENAI ? "OPENAI_API_KEY" : "ANTHROPIC_API_KEY"))
                .orElse("");
        var key = p.getProperty("apiKey", envKey);
        var model = p.getProperty("model", switch (provider) {
            case OPENAI -> DEFAULT_OPENAI;
            case CODEX -> "";
            case ANTHROPIC -> DEFAULT_CLAUDE;
        });
        var effort = Effort.MEDIUM;
        for (var e : Effort.values()) {
            if (e.name().equalsIgnoreCase(p.getProperty("effort", "").strip())) {
                effort = e;
            }
        }
        var auth = "console".equalsIgnoreCase(p.getProperty("auth", "").strip()) ? Auth.CONSOLE : Auth.KEY;
        return new AgentSettings(provider, key.isBlank() ? envKey : key, model, p.getProperty("baseUrl", ""), effort,
                auth);
    }

    /** Writes the settings to {@link #file()}, readable by this user only where the system allows. */
    public void save() throws IOException {
        var p = new Properties();
        p.setProperty("provider", provider.name().toLowerCase(java.util.Locale.ROOT));
        p.setProperty("apiKey", apiKey);
        p.setProperty("model", model);
        p.setProperty("baseUrl", baseUrl);
        p.setProperty("effort", effort.name().toLowerCase(java.util.Locale.ROOT));
        p.setProperty("auth", auth.name().toLowerCase(java.util.Locale.ROOT));
        Files.createDirectories(file().getParent());
        try (var out = Files.newBufferedWriter(file())) {
            p.store(out, "Lotuspad agent settings");
        }
        try {
            Files.setPosixFilePermissions(file(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException e) {
            // not a POSIX file system
        }
    }
}
