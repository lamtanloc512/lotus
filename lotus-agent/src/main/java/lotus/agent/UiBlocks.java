package lotus.agent;

/**
 * What every backend is told about Lotuspad's chat. Always: a file or folder it names is a Markdown
 * link to its absolute path ({@link #REFERENCES}, ADR 0099), so a press opens it whatever folder
 * the reply was written in. While the setting is on ({@link #on}), generative UI too (ADR 0075):
 * when a table, chart, form or choice helps more than prose, a reply holds a {@code ```a2ui} block
 * of A2UI v0.9 components, which Lotuspad draws in the conversation. Sent as Lotuspad's own
 * prompt's last part ({@link lotus.agent.scope.AgentOptions#generativeUi}), Claude Code's {@code
 * --append-system-prompt} and Codex's developer instructions ({@link #instructions}): the
 * command-line backends read it when they start a process, so a change holds from their next one.
 */
public final class UiBlocks {

  private UiBlocks() {}

  /** How to name a file or folder so the reader can open it; sent whatever the setting says. */
  public static final String REFERENCES =
      """
      When you name a file or folder in a reply, write it as a Markdown link whose target is its \
      absolute path, a line as :N, a folder ending in /: [Harness.java:120](/home/me/app/src/Harness.java:120), \
      [src/](/home/me/app/src/). Wrap a target with spaces in <>: [Notes.md](</home/me/My Docs/Notes.md>). \
      Keep the label short; Lotuspad shows it and opens the target.\
      """;

  /** The generative UI instructions, kept short: they go with every request. */
  public static final String INSTRUCTIONS =
      """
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
      button sends you its action and context as the next message. For an answer the options may not cover \
      ("Other"), put a TextField bound to its own path beside the ChoicePicker and both paths in the Button's \
      context. Use real numbers and say where they come \
      from; no HTML or scripts. Answer in plain text when a UI adds nothing.\
      """;

  private static volatile boolean on = true;

  /** Whether the backends are told; set from the settings whenever they are applied. */
  public static boolean on() {
    return on;
  }

  /** Tells the backends from their next process on ({@code true}), or stops telling them. */
  public static void on(boolean tell) {
    on = tell;
  }

  /** What a backend is told now: {@link #REFERENCES}, then {@link #INSTRUCTIONS} while on. */
  public static String instructions() {
    return instructions(on);
  }

  /** {@link #REFERENCES}, then {@link #INSTRUCTIONS} when {@code ui}. */
  public static String instructions(boolean ui) {
    return ui ? REFERENCES + "\n\n" + INSTRUCTIONS : REFERENCES;
  }

  /** The row a backend's context shows for {@link #REFERENCES}: sent with every request. */
  public static Context.Part references() {
    return new Context.Part(
        Context.Kind.SYSTEM,
        "File links",
        "Lotuspad",
        REFERENCES.length(),
        Context.Sent.EVERY,
        "Name files and folders as links to their absolute paths");
  }

  /**
   * The row a backend's context shows for the generative UI instructions: sent with every request,
   * or off in Settings.
   */
  public static Context.Part part(boolean sent) {
    return new Context.Part(
        Context.Kind.SYSTEM,
        "Generative UI",
        "Lotuspad",
        sent ? INSTRUCTIONS.length() : 0,
        sent ? Context.Sent.EVERY : Context.Sent.NEVER,
        sent ? "How to write a2ui blocks Lotuspad draws in the chat" : "Off in Settings");
  }

  /** {@link #instructions()} as a TOML basic string, for a {@code -c key=value} override. */
  public static String toml() {
    return toml(instructions());
  }

  /** {@code text} as a TOML basic string. */
  static String toml(String text) {
    var out = new StringBuilder("\"");
    for (char c : text.toCharArray()) {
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
