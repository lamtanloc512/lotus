package lotus.pad;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.Plugins;

/**
 * What the Customize section's add forms make, worked out purely: the file of a new skill, command
 * or subagent with its first text, and whether a name will do (an MCP server is {@link
 * McpDraft}'s).
 *
 * <p>Laws ({@code NewPartsLawsTest}): the text of a new part reads back, by the agent's own reader,
 * with its name and description; a part's file stays in the folder it is made in; the prompt that
 * has the agent draft a part names the part's file, holds what the user wrote verbatim, and gives
 * the format rules of the part's kind.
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

  /**
   * The first request of a session that drafts part {@code name} of {@code kind} in {@code file},
   * made already with its first text, from what the user says it should do in {@code wish}: the one
   * file to write, the format of its kind, and nothing else to touch.
   */
  static String prompt(Kind kind, String name, Path file, String wish) {
    return "Write the "
        + kind.label.toLowerCase(Locale.ROOT)
        + " \""
        + name
        + "\" for a coding agent, in the file "
        + file
        + ". The file is there with a placeholder; replace all of its text. Change that one file"
        + " only: create, edit or delete no other file, and run no command that changes"
        + " anything. Ask no questions; where the request leaves something open, choose what"
        + " serves it best.\n\nWhat it should do, in the user's words:\n\n"
        + wish
        + "\n\nThe format:\n"
        + rules(kind, name)
        + "\n\nWrite it in plain, direct sentences, and keep to what the request needs. When the"
        + " file is written, say in one or two sentences what it does.";
  }

  private static String rules(Kind kind, String name) {
    return switch (kind) {
      case SKILL ->
          "- The file is a SKILL.md. It starts with YAML frontmatter between two --- lines,"
              + " holding exactly two keys: name: "
              + name
              + " (keep it as it is), and description: one line that says what the skill does"
              + " and when to use it. The agent reads only the description to decide whether to"
              + " load the skill, so name the tasks, situations and words that should bring it"
              + " in.\n- After the frontmatter, a Markdown body: the steps to follow, with the"
              + " rules, checks and short examples the work needs.";
      case COMMAND ->
          "- The file is a custom command the user runs by typing /"
              + name
              + " in the composer, followed by what they want.\n- It may start with YAML"
              + " frontmatter between two --- lines: description: one line shown in the list of"
              + " commands, and argument-hint: what the user types after the command.\n- The"
              + " body is Markdown: the prompt the agent receives when the user runs the command."
              + " Write $ARGUMENTS where what the user types after /"
              + name
              + " belongs.";
      case AGENT ->
          "- The file defines a subagent the main agent hands focused work to. It starts with"
              + " YAML frontmatter between two --- lines, holding: name: "
              + name
              + " (keep it as it is); description: one line that says when the main agent should"
              + " hand work to it; tools: a comma-separated list of the tools it needs and no"
              + " more, such as Read, Grep, Glob, Edit, Write, Bash, WebFetch; model: sonnet,"
              + " opus, haiku, or inherit for the main agent's.\n- After the frontmatter, its"
              + " system prompt in Markdown: who it is, how it works, and what it reports back.";
    };
  }
}
