package lotus.agent.setup;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.agent.Lifecycle;
import lotus.agent.McpServers;

/**
 * What a target gets: the items Lotuspad has for a project ({@link Entry}), each kept when the
 * layers of switches leave it on for the target and, for a plugin's part, leave its plugin on too.
 * Pure.
 *
 * <p>Laws ({@code EffectiveLawsTest}): an item switched off for a target is never in what it gets;
 * with an empty project layer a target gets what the global layer alone gives; a part of a plugin
 * that is off is never there; what a target gets is a sub-list of the inventory, in its order.
 */
public final class Effective {

  private Effective() {}

  /** What an item is made of, for a projection to hand over. */
  public sealed interface Payload {
    /** An MCP server. */
    record Server(McpServers.Server value) implements Payload {
      public Server {
        Objects.requireNonNull(value, "value");
      }
    }

    /** A folder: a plugin's root, or a skill's folder with its {@code SKILL.md}. */
    record Folder(Path path) implements Payload {
      public Folder {
        Objects.requireNonNull(path, "path");
      }
    }

    /** A file: a command's or a subagent's Markdown. */
    record File(Path path) implements Payload {
      public File {
        Objects.requireNonNull(path, "path");
      }
    }

    /** A lifecycle hook command. */
    record Hook(Lifecycle.Command value) implements Payload {
      public Hook {
        Objects.requireNonNull(value, "value");
      }
    }
  }

  /**
   * One item Lotuspad has for a project.
   *
   * @param item what it is
   * @param origin where it came from
   * @param plugin the id of the plugin it is part of, or {@code ""}
   * @param payload what it is made of
   */
  public record Entry(Item item, Origin origin, String plugin, Payload payload) {
    public Entry {
      Objects.requireNonNull(item, "item");
      Objects.requireNonNull(origin, "origin");
      Objects.requireNonNull(plugin, "plugin");
      Objects.requireNonNull(payload, "payload");
    }

    /** Whether it is part of a plugin. */
    public boolean inPlugin() {
      return !plugin.isEmpty();
    }
  }

  /** Whether {@code target} gets {@code e} under {@code switches}. */
  public static boolean on(Entry e, Switches switches, Target target) {
    return switches.on(e.item(), target)
        && (!e.inPlugin() || switches.on(Item.plugin(e.plugin()), target));
  }

  /** What {@code target} gets of {@code inventory} under {@code switches}, in order. */
  public static List<Entry> of(List<Entry> inventory, Switches switches, Target target) {
    return inventory.stream().filter(e -> on(e, switches, target)).toList();
  }
}
