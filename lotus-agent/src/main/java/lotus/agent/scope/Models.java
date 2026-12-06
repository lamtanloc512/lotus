package lotus.agent.scope;

import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.extensions.model.anthropic.AnthropicChatModel;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import reactor.core.publisher.Flux;

/** The AgentScope model for some {@link AgentSettings}. */
final class Models {

    private Models() {
    }

    /** Room for the answer, thinking included; streamed, so a long one does not time out. */
    static final int MAX_TOKENS = 64_000;

    /** The model {@code s} names; with the Console account, tokens come from {@code tokens}. */
    static Model of(AgentSettings s, Supplier<String> tokens) {
        return of(s, tokens, "");
    }

    /**
     * The model {@code s} names, its requests cached as {@link Caching#of} says: an OpenAI-compatible model's carry
     * marks or {@code cacheKey} ({@code ""}: none) as its provider reads them.
     */
    static Model of(AgentSettings s, Supplier<String> tokens, String cacheKey) {
        return of(s, tokens, cacheKey, Caching.of(s));
    }

    /** As above, cached as {@code caching} says whatever the host. */
    static Model of(AgentSettings s, Supplier<String> tokens, String cacheKey, Caching caching) {
        return switch (s.provider()) {
            case ANTHROPIC -> s.console() ? new Signed(s, tokens)
                    : claude(s, b -> b.apiKey(s.apiKey()), headers(s, cacheKey));
            case CODEX, CLAUDE_CODE, OPENCODE -> throw new IllegalArgumentException(s.provider()
                    + " runs the agent itself; see lotus.agent.codex.Codex and lotus.agent.claude.ClaudeCode");
            case OPENAI -> openai(s, cacheKey, caching, headers(s, cacheKey));
        };
    }

    /** An OpenAI-compatible model for {@code s}, cached as {@code caching} says, each request carrying {@code headers}. */
    static Model openai(AgentSettings s, String cacheKey, Caching caching, Map<String, String> headers) {
        var b = OpenAIChatModel.builder().apiKey(s.apiKey().isBlank() ? "none" : s.apiKey()).modelName(s.model())
                .stream(true);
        var options = GenerateOptions.builder();
        if (s.effort() != AgentSettings.Effort.LOW) {
            options.reasoningEffort(s.effort().reasoning);
        }
        switch (caching.kind()) {
            case MARKS -> options.cacheControl(true);
            case KEYED -> {
                if (!cacheKey.isBlank()) {
                    options.additionalBodyParam("prompt_cache_key", cacheKey);
                }
            }
            case AUTOMATIC -> { }
        }
        headers.forEach(options::additionalHeader);
        b.generateOptions(options.build());
        if (!s.baseUrl().isBlank()) {
            b.baseUrl(s.baseUrl());
        }
        return b.build();
    }

    /** What every request carries for OpenCode (Zen and Go) to route it: the session it is of. */
    static final String OPENCODE_SESSION = "x-opencode-session";

    /**
     * The headers {@code s}'s service wants on every request: for OpenCode, {@code x-opencode-session} (Go refuses a
     * request without it), the folder's own key {@code session} or, without one, a key made once per process; for any
     * other service none. Pure but for that one key.
     */
    static Map<String, String> headers(AgentSettings s, String session) {
        var host = s.host();
        if (!host.equals(Services.ZEN.host()) && !host.equals(Services.GO.host())) {
            return Map.of();
        }
        return Map.of(OPENCODE_SESSION, session.isBlank() ? PROCESS : session);
    }

    private static final String PROCESS = "lotus-" + java.util.UUID.randomUUID();

    /** The tokens of settings that use a key, not the Console account: there are none. */
    static final Supplier<String> NO_TOKENS = () -> {
        throw new IllegalStateException("Not signed in to an Anthropic Console account");
    };

    /** {@link #of(AgentSettings, Supplier)} for settings with a key. */
    static Model of(AgentSettings s) {
        return of(s, NO_TOKENS);
    }

    /**
     * Claude with adaptive thinking (the current models reject a fixed thinking budget) at the chosen effort,
     * authenticated as {@code auth} says, with prompt caching: the tools and the system prompt, and the
     * conversation up to its newest message, are marked to be cached, so each step reads what the step before
     * wrote at a tenth of the price.
     */
    static AnthropicChatModel claude(AgentSettings s,
                                     java.util.function.UnaryOperator<AnthropicChatModel.Builder> auth) {
        return claude(s, auth, Map.of());
    }

    /** As above, every request carrying {@code headers}. */
    static AnthropicChatModel claude(AgentSettings s,
                                     java.util.function.UnaryOperator<AnthropicChatModel.Builder> auth,
                                     Map<String, String> headers) {
        var options = GenerateOptions.builder().maxTokens(MAX_TOKENS).cacheControl(true)
                .additionalBodyParam("thinking", Map.of("type", "adaptive"))
                .additionalBodyParam("output_config", Map.of("effort", s.effort().claude));
        headers.forEach(options::additionalHeader);
        var b = auth.apply(AnthropicChatModel.builder()).modelName(s.model()).stream(true)
                .contextWindowSize(s.contextWindow())
                .defaultOptions(options.build());
        if (!s.baseUrl().isBlank()) {
            b.baseUrl(s.baseUrl());
        }
        return b.build();
    }

    /**
     * Claude with the Console account: a new client whenever {@code ant} hands out a new token, so a run never
     * goes out with an expired one. Engine: keeps the client for the current token; thread-safe.
     */
    static final class Signed implements Model {
        private final AgentSettings settings;
        private final Supplier<String> tokens;
        private String token = "";
        private AnthropicChatModel model;

        Signed(AgentSettings settings, Supplier<String> tokens) {
            this.settings = Objects.requireNonNull(settings, "settings");
            this.tokens = Objects.requireNonNull(tokens, "tokens");
        }

        private synchronized AnthropicChatModel current() {
            var now = tokens.get();
            if (model == null || !now.equals(token)) {
                token = now;
                model = claude(settings, b -> b.authToken(now));
            }
            return model;
        }

        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            return Flux.defer(() -> current().stream(messages, tools, options));
        }

        @Override
        public String getModelName() {
            return settings.model();
        }

        @Override
        public int getContextWindowSize() {
            return settings.contextWindow();
        }

        @Override
        public boolean supportsToolChoiceSpecific() {
            return false; // the current Claude models reject a forced tool choice
        }
    }
}
