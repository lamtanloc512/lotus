package lotus.pad;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.Plugins;
import lotus.api.Result;

/**
 * What the Customize section's add forms make, worked out purely: an MCP server from the line the
 * user typed (a command, or an address), and the file of a new skill, command or subagent with its
 * first text.
 *
 * <p>Laws ({@code NewPartsLawsTest}): a command line written with its words quoted reads back as
 * its program, arguments and leading {@code NAME=value} variables; an {@code http(s)} address reads
 * as an HTTP server, or SSE when its path ends in {@code /sse}; the text of a new part reads back,
 * by the agent's own reader, with its name and description; a part's file stays in the folder it is
 * made in.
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
   * The server {@code name} that {@code line} describes: an {@code http://} or {@code https://}
   * address, or a command line (words split at blanks, quotes keep a word whole) whose leading
   * {@code NAME=value} words are variables for its environment.
   */
  static Result<McpServers.Server> server(String name, String line) {
    var problem = nameProblem(name);
    if (problem.isPresent()) {
      return Result.err(problem.get());
    }
    var target = line.strip();
    if (target.startsWith("http://") || target.startsWith("https://")) {
      try {
        var uri = URI.create(target);
        if (uri.getHost() == null || target.chars().anyMatch(Character::isWhitespace)) {
          return Result.err("That address has no host");
        }
        var path = Optional.ofNullable(uri.getPath()).orElse("");
        var kind = path.endsWith("/sse") ? McpServers.Kind.SSE : McpServers.Kind.HTTP;
        return Result.ok(
            new McpServers.Server(name, kind, "", List.of(), Map.of(), target, Map.of()));
      } catch (IllegalArgumentException e) {
        return Result.err("That is not an address: " + e.getMessage());
      }
    }
    var words = new ArrayList<>(Terminals.words(target));
    var env = new LinkedHashMap<String, String>();
    while (!words.isEmpty() && words.getFirst().matches("[A-Za-z_][A-Za-z0-9_]*=.*")) {
      var w = words.removeFirst();
      env.put(w.substring(0, w.indexOf('=')), w.substring(w.indexOf('=') + 1));
    }
    if (words.isEmpty()) {
      return Result.err("Give the command that starts it, or its address");
    }
    return Result.ok(
        new McpServers.Server(
            name,
            McpServers.Kind.STDIO,
            words.getFirst(),
            words.subList(1, words.size()),
            env,
            "",
            Map.of()));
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
