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
                var b = AnthropicChatModel.builder().apiKey(s.apiKey()).modelName(s.model()).stream(true);
                if (!s.baseUrl().isBlank()) {
                    b.baseUrl(s.baseUrl());
                }
                yield b.build();
            }
            case OPENAI -> {
                var b = OpenAIChatModel.builder().apiKey(s.apiKey().isBlank() ? "none" : s.apiKey()).modelName(s.model())
                        .stream(true);
                if (!s.baseUrl().isBlank()) {
                    b.baseUrl(s.baseUrl());
                }
                yield b.build();
            }
        };
    }
}
