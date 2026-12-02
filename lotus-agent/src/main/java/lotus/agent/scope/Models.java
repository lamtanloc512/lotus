package lotus.agent.scope;

import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.anthropic.AnthropicChatModel;
import io.agentscope.extensions.model.openai.OpenAIChatModel;

/** The AgentScope model for some {@link AgentSettings}. */
final class Models {

    private Models() {
    }

    static Model of(AgentSettings s) {
        return switch (s.provider()) {
            case ANTHROPIC -> {
                var b = AnthropicChatModel.builder().apiKey(s.apiKey()).modelName(s.model()).stream(true)
                        .contextWindowSize(s.contextWindow());
                if (s.effort().budget > 0) { // extended thinking: the budget, and room to answer after it
                    b.defaultOptions(io.agentscope.core.model.GenerateOptions.builder()
                            .additionalBodyParam("thinking", java.util.Map.of("type", "enabled", "budget_tokens",
                                    s.effort().budget))
                            .maxTokens(s.effort().budget + 16_000).build());
                }
                if (!s.baseUrl().isBlank()) {
                    b.baseUrl(s.baseUrl());
                }
                yield b.build();
            }
            case OPENAI -> {
                var b = OpenAIChatModel.builder().apiKey(s.apiKey().isBlank() ? "none" : s.apiKey()).modelName(s.model())
                        .stream(true);
                if (s.effort() != AgentSettings.Effort.LOW) {
                    b.generateOptions(io.agentscope.core.model.GenerateOptions.builder()
                            .reasoningEffort(s.effort().reasoning).build());
                }
                if (!s.baseUrl().isBlank()) {
                    b.baseUrl(s.baseUrl());
                }
                yield b.build();
            }
        };
    }
}
