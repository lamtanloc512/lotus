package lotus.agent.scope;

import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.DefaultToolResultConverter;
import java.lang.reflect.Type;
import java.util.List;

/**
 * A tool's text goes to the model as it is, not as a JSON string: quoting it doubles every backslash and quote,
 * which costs tokens and makes an edit's {@code old_string} harder to copy exactly. Anything else is converted as
 * AgentScope converts it. Stateless.
 */
public final class PlainText extends DefaultToolResultConverter {

    @Override
    public ToolResultBlock convert(Object result, Type returnType) {
        return result instanceof CharSequence text
                ? ToolResultBlock.of(List.of(TextBlock.builder().text(text.toString()).build()))
                : super.convert(result, returnType);
    }
}
