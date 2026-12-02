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
 */
public record AgentSettings(Provider provider, String apiKey, String model, String baseUrl) {

    /** Who serves the model. */
    public enum Provider {
        /** Anthropic's Claude. */
        ANTHROPIC,
        /** OpenAI, or any service that speaks its chat API. */
        OPENAI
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
    }

    /** Whether a key is set (a local service may not need one, but must then have an address). */
    public boolean ready() {
        return !apiKey.isBlank() || !baseUrl.isBlank();
    }

    /** These settings with {@code key}. */
    public AgentSettings withKey(String key) {
        return new AgentSettings(provider, key.strip(), model, baseUrl);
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
        var provider = "openai".equalsIgnoreCase(p.getProperty("provider", "")) ? Provider.OPENAI : Provider.ANTHROPIC;
        var envKey = Optional.ofNullable(System.getenv(provider == Provider.OPENAI ? "OPENAI_API_KEY" : "ANTHROPIC_API_KEY"))
                .orElse("");
        var key = p.getProperty("apiKey", envKey);
        var model = p.getProperty("model", provider == Provider.OPENAI ? DEFAULT_OPENAI : DEFAULT_CLAUDE);
        return new AgentSettings(provider, key.isBlank() ? envKey : key, model, p.getProperty("baseUrl", ""));
    }

    /** Writes the settings to {@link #file()}, readable by this user only where the system allows. */
    public void save() throws IOException {
        var p = new Properties();
        p.setProperty("provider", provider.name().toLowerCase(java.util.Locale.ROOT));
        p.setProperty("apiKey", apiKey);
        p.setProperty("model", model);
        p.setProperty("baseUrl", baseUrl);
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
