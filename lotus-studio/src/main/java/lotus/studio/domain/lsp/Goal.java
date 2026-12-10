package lotus.studio.domain.lsp;

/** Where a question about a name goes: what the servers are asked for. */
public enum Goal {
  DEFINITION("definition"),
  DECLARATION("declaration"),
  IMPLEMENTATION("implementation"),
  TYPE_DEFINITION("type definition"),
  REFERENCES("references");

  private final String label;

  Goal(String label) {
    this.label = label;
  }

  /** How it is named to the user ({@code "type definition"}). */
  public String label() {
    return label;
  }
}
