package lotus.studio.domain.agent;

import java.util.Set;
import lotus.agent.Json;
import lotus.agent.Session;

/**
 * How one tool call reads in the conversation: its arguments, a sentence in the tense of its state,
 * and the short line its row in an open group shows. Pure functions on values.
 *
 * <p>Laws ({@code CallsLawsTest}): {@link #what} is what {@link #label} says after its verb; {@link
 * #host} of an address with a host is the host a URI reads; a call that is not a command and whose
 * tool has no short name ({@link Steps#title}) says nothing after its name ({@link #did}).
 */
public final class Calls {

  private Calls() {}

  /** The tools that run a shell command. */
  public static final Set<String> COMMANDS = Set.of("execute", "execute_outside_sandbox");

  /**
   * A string argument of a tool's JSON input (top-level object only, the last duplicate wins), or
   * {@code ""} when the input is not a JSON object or lacks it.
   */
  public static String arg(String json, String name) {
    return Json.object(json).flatMap(o -> o.text(name)).orElse("");
  }

  /**
   * What a row shows for argument {@code name}: its value, or the whole raw input when that is not
   * a JSON object.
   */
  public static String shown(String json, String name) {
    return Json.object(json).isPresent() ? arg(json, name) : json;
  }

  /**
   * How {@code tool} reads as a sentence in the tense of its state ({@link Steps.Tense}): "Ran a
   * command" once it ended, "Running a command" while it runs, "Run a command" while it waits for
   * the user's yes.
   */
  public static String summary(Session.Tool tool) {
    var input = tool.input();
    var t = Steps.Tense.of(tool.state());
    return switch (tool.name()) {
      case "read_file" -> t.verb("Read", "Reading", "Read") + " " + tool.path();
      case "list_files" ->
          t.verb("Listed", "Listing", "List")
              + " "
              + (tool.path().isEmpty() ? "the folder" : tool.path());
      case "glob_files" ->
          t.verb("Found", "Finding", "Find") + " files matching " + arg(input, "pattern");
      case "grep_files" ->
          t.verb("Searched", "Searching", "Search") + " for " + arg(input, "pattern");
      case "write_file" -> t.verb("Wrote", "Writing", "Write") + " " + tool.path();
      case "edit_file", "multi_edit", "notebook_edit" ->
          t.verb("Edited", "Editing", "Edit") + " " + tool.path();
      case "execute" -> t.verb("Ran", "Running", "Run") + " a command";
      case "execute_outside_sandbox" ->
          t.verb("Ran", "Running", "Run") + " a command outside the sandbox";
      case "web_fetch" ->
          t.verb("Fetched", "Fetching", "Fetch")
              + " "
              + (arg(input, "url").isBlank() ? "a page" : host(arg(input, "url")));
      case "web_search" ->
          t.verb("Searched", "Searching", "Search") + " the web for " + cut(arg(input, "query"));
      default -> t.verb("Used", "Using", "Use") + " " + tool.name();
    };
  }

  /**
   * How a call reads as a row of an open group: a command by its first line, else {@link #summary}.
   */
  public static String label(Session.Tool tool) {
    return COMMANDS.contains(tool.name())
        ? Steps.Tense.of(tool.state()).verb("Ran", "Running", "Run")
            + " "
            + shown(tool.input(), "command").strip().lines().findFirst().orElse("a command")
        : summary(tool);
  }

  /** What {@link #label} says after its verb: a command's first line, a path, a pattern. */
  public static String what(Session.Tool tool) {
    var label = label(tool);
    int space = label.indexOf(' ');
    return space < 0 ? "" : label.substring(space + 1);
  }

  /**
   * What a call did, as its row in an open group says it after its tool's name: what the agent said
   * a command does when it said so, else {@link #what}; nothing for a tool of its own, whose name
   * says it.
   */
  public static String did(Session.Tool tool) {
    if (COMMANDS.contains(tool.name())) {
      var description = arg(tool.input(), "description").strip();
      return description.isEmpty() ? what(tool) : description;
    }
    return Steps.title(tool).equals(tool.name()) ? "" : what(tool);
  }

  /** Whether what {@link #label} says after its verb is code: a command, or a file call's path. */
  public static boolean code(Session.Tool tool) {
    return switch (tool.name()) {
      case "execute", "execute_outside_sandbox" -> true;
      case "read_file", "write_file", "edit_file", "multi_edit", "notebook_edit", "list_files" ->
          !tool.path().isEmpty();
      default -> false;
    };
  }

  /**
   * The host of an address ({@code https://user@example.com:8080/a} is {@code example.com}), or the
   * address itself, cut at 60 characters, when it has none.
   */
  public static String host(String url) {
    var text = url.strip();
    int scheme = text.indexOf("://");
    if (scheme > 0 && text.substring(0, scheme).matches("[A-Za-z][A-Za-z0-9+.-]*")) {
      var rest = text.substring(scheme + 3);
      int end = rest.length();
      for (var c : new char[] {'/', '?', '#'}) {
        int at = rest.indexOf(c);
        if (at >= 0) {
          end = Math.min(end, at);
        }
      }
      var authority = rest.substring(0, end);
      authority = authority.substring(authority.lastIndexOf('@') + 1);
      int colon =
          authority.startsWith("[") ? authority.indexOf(']') + 1 : authority.lastIndexOf(':');
      var host =
          colon <= 0 || colon >= authority.length() ? authority : authority.substring(0, colon);
      if (host.matches("[A-Za-z0-9.-]+|\\[[0-9A-Fa-f:.]+]")) {
        return host;
      }
    }
    return text.length() > 60 ? text.substring(0, 60) + "…" : text;
  }

  private static String cut(String text) {
    return text.length() > 60 ? text.substring(0, 59) + "…" : text;
  }

  /** What a running call is doing, as the live line says it. */
  public static String running(Session.Tool tool) {
    var input = tool.input();
    return switch (tool.name()) {
      case "read_file" -> "Reading " + tool.path();
      case "list_files" -> "Listing " + (tool.path().isEmpty() ? "the folder" : tool.path());
      case "glob_files" -> "Finding files matching " + arg(input, "pattern");
      case "grep_files" -> "Searching for " + arg(input, "pattern");
      case "write_file" -> "Writing " + tool.path();
      case "edit_file", "multi_edit", "notebook_edit" -> "Editing " + tool.path();
      case "execute", "execute_outside_sandbox" ->
          "Running " + cut(shown(input, "command").strip().lines().findFirst().orElse("a command"));
      case "web_fetch" ->
          arg(input, "url").isBlank() ? "Fetching a page" : "Fetching " + host(arg(input, "url"));
      case "web_search" -> "Searching the web for " + cut(arg(input, "query"));
      case "todo_write" -> "Planning";
      default -> "Using " + tool.name();
    };
  }
}
