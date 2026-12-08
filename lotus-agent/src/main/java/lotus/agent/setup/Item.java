package lotus.agent.setup;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.Lifecycle;

/**
 * One thing the agent may use, by kind and name: an MCP server, a plugin (its id, {@code
 * name@market}), a skill, a command, a subagent or a lifecycle hook (named as {@link
 * lotus.agent.Lifecycle.Command#name} names it). A plugin's parts are named as the agent calls them
 * ({@code acme:review}, {@code plugin:acme:db}). A value.
 *
 * <p>Law ({@code SwitchesLawsTest}): {@code parse(i.key())} is {@code i}.
 *
 * @param kind what it is
 * @param name its name
 */
public record Item(Kind kind, String name) {

  /** What an item is. */
  public enum Kind {
    MCP("MCP servers"),
    PLUGIN("Plugins"),
    SKILL("Skills"),
    COMMAND("Commands"),
    AGENT("Subagents"),
    HOOK("Hooks");

    private final String title;

    Kind(String title) {
      this.title = title;
    }

    /** Its group's name on the page. */
    public String title() {
      return title;
    }

    /** Its name in a key: {@code mcp}, {@code plugin}… */
    public String key() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  public Item {
    Objects.requireNonNull(kind, "kind");
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("an item needs a name");
    }
  }

  /** It as one word: {@code skill:review}. */
  public String key() {
    return kind.key() + ":" + name;
  }

  /** The item {@code key} names, if it names one. */
  public static Optional<Item> parse(String key) {
    int colon = key.indexOf(':');
    if (colon <= 0 || colon == key.length() - 1) {
      return Optional.empty();
    }
    var kind = key.substring(0, colon);
    for (var k : Kind.values()) {
      if (k.key().equals(kind)) {
        return Optional.of(new Item(k, key.substring(colon + 1)));
      }
    }
    return Optional.empty();
  }

  /** An MCP server. */
  public static Item mcp(String name) {
    return new Item(Kind.MCP, name);
  }

  /** A plugin, by id. */
  public static Item plugin(String id) {
    return new Item(Kind.PLUGIN, id);
  }

  /** A skill. */
  public static Item skill(String name) {
    return new Item(Kind.SKILL, name);
  }

  /** A command. */
  public static Item command(String name) {
    return new Item(Kind.COMMAND, name);
  }

  /** A subagent. */
  public static Item agent(String name) {
    return new Item(Kind.AGENT, name);
  }

  /** A lifecycle hook command. */
  public static Item hook(Lifecycle.Command command) {
    return new Item(Kind.HOOK, command.name());
  }
}
