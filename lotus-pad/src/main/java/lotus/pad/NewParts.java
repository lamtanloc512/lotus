package lotus.pad;

import java.nio.file.Path;
import java.util.Optional;
import lotus.agent.Plugins;

/**
 * What the Customize section's add forms make, worked out purely: the file of a new skill, command
 * or subagent with its first text, and whether a name will do (an MCP server is {@link
 * McpDraft}'s).
 *
 * <p>Laws ({@code NewPartsLawsTest}): the text of a new part reads back, by the agent's own reader,
 * with its name and description; a part's file stays in the folder it is made in.
 */
final class NewParts {

  private NewParts() {}

  /** A part made from a template. */
  enum Kind {
    /** A skill: a folder with a {@code SKILL.md}. */
    SKILL("Skill", "skills"),
    /** A command the user types as {@code /name}. */
    COMMAND("Command", "commands"),
    /** A subagent the agent can hand work to. */
    AGENT("Subagent", "agents");

    final String label;
    final String folder;

    Kind(String label, String folder) {
      this.label = label;
      this.folder = folder;
    }
  }

  /** Why {@code name} cannot name a server or a part, if it cannot. */
  static Optional<String> nameProblem(String name) {
    if (name.isBlank()) {
      return Optional.of("Give it a name");
    }
    return Plugins.validName(name)
        ? Optional.empty()
        : Optional.of(
            "A name is letters, digits, dots, dashes and underscores, starting with a letter or"
                + " digit");
  }

  /**
   * Where part {@code name} of {@code kind} goes under {@code base} ({@code ~/.lotuspad} or a
   * project's {@code .claude}).
   */
  static Path file(Kind kind, Path base, String name) {
    var dir = base.resolve(kind.folder);
    return kind == Kind.SKILL ? dir.resolve(name).resolve("SKILL.md") : dir.resolve(name + ".md");
  }

  /**
   * The first text of part {@code name} of {@code kind}, saying what it is for in {@code
   * description} (one line).
   */
  static String text(Kind kind, String name, String description) {
    var about = description.strip().replaceAll("\\s+", " ");
    if (about.isEmpty()) {
      about = "What " + name + " is for";
    }
    if (about.startsWith("\"") || about.startsWith("'")) {
      about = "\"" + about + "\"";
    }
    return switch (kind) {
      case SKILL ->
          "---\nname: "
              + name
              + "\ndescription: "
              + about
              + "\n---\n\n# "
              + name
              + "\n\nWhen to use this skill, and the steps to follow.\n";
      case COMMAND ->
          "---\ndescription: "
              + about
              + "\n---\n\nWhat to do when the user types /"
              + name
              + ". What they type after it: $ARGUMENTS\n";
      case AGENT ->
          "---\nname: "
              + name
              + "\ndescription: "
              + about
              + "\n---\n\nYou are "
              + name
              + ". Say what you do, how, and what you report back.\n";
    };
  }
}
