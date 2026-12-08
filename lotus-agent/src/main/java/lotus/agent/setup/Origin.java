package lotus.agent.setup;

/** Where an item came from, as the page shows it. A value. */
public enum Origin {
  /** Made in Lotuspad, or put in {@code ~/.lotuspad} by hand. */
  LOTUS("lotus", "Lotuspad"),
  /** Imported from Claude Code. */
  CLAUDE_CODE("claude", "From Claude Code"),
  /** Imported from Codex. */
  CODEX("codex", "From Codex"),
  /** The project's own, in its {@code .lotuspad}, {@code .claude} or {@code .mcp.json}. */
  PROJECT("project", "Project"),
  /**
   * This project's for this user alone, in {@code ~/.lotuspad/projects} ({@link McpScope#LOCAL}).
   */
  LOCAL("local", "Local"),
  /** Part of a plugin. */
  PLUGIN("plugin", "Plugin");

  private final String key;
  private final String title;

  Origin(String key, String title) {
    this.key = key;
    this.title = title;
  }

  /** Its word in a ledger's source keys. */
  public String key() {
    return key;
  }

  /** As the page shows it. */
  public String title() {
    return title;
  }
}
