package lotus.agent.scope;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The services Lotuspad knows by name: where each is, which protocol it speaks and what its keys look like. Any
 * other address works too; these only save typing. Pure data.
 */
public final class Services {

    private Services() {
    }

    /**
     * A service.
     *
     * @param name     what Settings calls it
     * @param provider the protocol it speaks
     * @param address  its address, or {@code ""} for the provider's own
     * @param keyHint  what its keys start with, as the key field's placeholder; {@code ""} when it needs none
     */
    public record Service(String name, AgentSettings.Provider provider, String address, String keyHint) {
        public Service {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(address, "address");
            Objects.requireNonNull(keyHint, "keyHint");
        }

        /** The host its keys are kept by. */
        public String host() {
            return AgentSettings.host(provider, address);
        }

        /** Whether it runs on this computer, where a key is usually not needed. */
        public boolean local() {
            return host().startsWith("localhost") || host().startsWith("127.0.0.1");
        }
    }

    /** OpenAI's own. */
    public static final Service OPENAI = new Service("OpenAI", AgentSettings.Provider.OPENAI, "", "sk-…");
    /** OpenRouter: hundreds of models behind one key. */
    public static final Service OPENROUTER = new Service("OpenRouter", AgentSettings.Provider.OPENAI,
            "https://openrouter.ai/api/v1", "sk-or-…");
    /** OpenCode Zen: models picked for coding agents, behind one key. */
    public static final Service ZEN = new Service("OpenCode Zen", AgentSettings.Provider.OPENAI,
            "https://opencode.ai/zen/v1", "sk-…");

    /**
     * OpenCode Go: OpenCode's subscription, its own models behind the same kind of key; OpenAI's API for most, and
     * Anthropic's for some, each named by its list.
     */
    public static final Service GO = new Service("OpenCode Go", AgentSettings.Provider.OPENAI,
            "https://opencode.ai/inference/go/openai/v1", "sk-…");

    /** The OpenAI-compatible services offered by name, in the order Settings shows them. */
    public static final List<Service> COMPATIBLE = List.of(OPENAI, OPENROUTER, ZEN, GO,
            new Service("DeepSeek", AgentSettings.Provider.OPENAI, "https://api.deepseek.com/v1", "sk-…"),
            new Service("Groq", AgentSettings.Provider.OPENAI, "https://api.groq.com/openai/v1", "gsk_…"),
            new Service("Ollama", AgentSettings.Provider.OPENAI, "http://localhost:11434/v1", ""),
            new Service("LM Studio", AgentSettings.Provider.OPENAI, "http://localhost:1234/v1", ""));

    /** The named service {@code s} sends to, if it is one: matched by host, so any path on it counts. */
    public static Optional<Service> of(AgentSettings s) {
        return of(s.provider(), s.baseUrl());
    }

    /** The named service at {@code address} for {@code provider}, matched by host. */
    public static Optional<Service> of(AgentSettings.Provider provider, String address) {
        if (provider.runsItself()) {
            return Optional.empty();
        }
        var host = AgentSettings.host(provider, address);
        return COMPATIBLE.stream().filter(s -> s.host().equals(host)).findFirst();
    }
}
