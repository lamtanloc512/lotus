package lotus.agent;

/**
 * What every backend is told about generative UI (ADR 0075): when a table, chart, form or choice helps more than
 * prose, a reply holds a {@code ```a2ui} block of A2UI v0.9 components, which Lotuspad draws in the conversation.
 * Sent as Lotuspad's own prompt's last part ({@link lotus.agent.scope.AgentOptions#generativeUi}), Claude Code's
 * {@code --append-system-prompt} and Codex's developer instructions, while the setting is on ({@link #on}): the
 * command-line backends read it when they start a process, so a change holds from their next one.
 */
public final class UiBlocks {

    private UiBlocks() {
    }

    /** The instructions, kept short: they go with every request. */
    public static final String INSTRUCTIONS = """
            Lotuspad draws generative UI in the chat. When a table, chart, form, choice or small dashboard helps \
            more than prose, write a fenced block with the language a2ui holding one JSON object: \
            {"surfaceId":"id","components":[...],"data":{...}}. Components are flat, each {"id","component",...props}; \
            the one with id "root" is drawn; children are listed by id. Catalog: Text(text, variant h1-h5|caption|body), \
            Row and Column(children, align start|center|end|stretch, justify start|center|end|spaceBetween), \
            List(children, listStyle ordered|unordered), Card(child), Divider, Tabs(tabs [{title, child}]), \
            Button(child: a Text's id, variant primary|default|borderless, action {"event":{"name","context":{"key":{"path":"/x"}}}}), \
            TextField(label, value), CheckBox(label, value), ChoicePicker(label, options [{label, value}], value: a list, \
            variant mutuallyExclusive|multipleSelection), Slider(label, min, max, value), Table(title, columns, rows, source), \
            Chart(kind bar|line|pie, title, labels, series [{name, values}]), Stat(label, value, delta). \
            Any prop may be {"path":"/x"} into data, and inputs write there; children may be \
            {"path":"/items","componentId":"row"}, whose paths without a leading slash read each item. A pressed \
            button sends you its action and context as the next message. Use real numbers and say where they come \
            from; no HTML or scripts. Answer in plain text when a UI adds nothing.""";

    private static volatile boolean on = true;

    /** Whether the backends are told; set from the settings whenever they are applied. */
    public static boolean on() {
        return on;
    }

    /** Tells the backends from their next process on ({@code true}), or stops telling them. */
    public static void on(boolean tell) {
        on = tell;
    }

    /** The row a backend's context shows for these instructions: sent with every request, or off in Settings. */
    public static lotus.agent.Context.Part part(boolean sent) {
        return new lotus.agent.Context.Part(lotus.agent.Context.Kind.SYSTEM, "Generative UI", "Lotuspad",
                sent ? INSTRUCTIONS.length() : 0, sent ? lotus.agent.Context.Sent.EVERY : lotus.agent.Context.Sent.NEVER,
                sent ? "How to write a2ui blocks Lotuspad draws in the chat" : "Off in Settings");
    }

    /** {@link #INSTRUCTIONS} as a TOML basic string, for a {@code -c key=value} override. */
    public static String toml() {
        var out = new StringBuilder("\"");
        for (char c : INSTRUCTIONS.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                default -> out.append(c);
            }
        }
        return out.append('"').toString();
    }
}
