package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Pattern;
import lotus.agent.FileChange;
import lotus.agent.Json;
import lotus.agent.Session;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Item;

/**
 * What the session's overview lists beside its facts and plan: its sub-agents at every depth, the
 * commands it left running in the background, the commands it ran, the files it changed, and what
 * the setup hands its runs. Each is read from the session's transcript and changes, never from a
 * process, so the overview says what the transcript last said.
 *
 * <p>Pure functions (FP). Laws ({@code OverviewLawsTest}): every sub-agent is placed once, after
 * its parent and one deeper; the commands are the transcript's commands, newest first; a background
 * command named again is its newest start, and one a read or stop later names takes that one's
 * state; a command started before item {@code from} that the transcript leaves running is {@link
 * Task#ENDED}; the changes are the session's, in path order.
 */
public final class Overview {

  private Overview() {}

  /** The names of the overview's sections, the keys that fold them ({@link #key}). */
  public enum Section {
    SESSION,
    WORKTREES,
    BOTS,
    PLAN,
    AGENTS,
    BACKGROUND,
    CUSTOMIZE,
    COMMANDS,
    CHANGES
  }

  /** The key of section {@code section} of session {@code session}, for {@link Agent#flip}. */
  public static String key(String session, Section section) {
    return session + ":overview:" + section.name().toLowerCase(java.util.Locale.ROOT);
  }

  /** How a background command is doing, as the transcript last said. */
  public enum Task {
    RUNNING("Running"),
    ENDED("Ended"),
    STOPPED("Stopped"),
    FAILED("Did not start");

    private final String label;

    Task(String label) {
      this.label = label;
    }

    /** The word the overview shows. */
    public String label() {
      return label;
    }
  }

  /**
   * A command left running. Value type.
   *
   * @param item where the call that started it stands in the transcript
   * @param name the name later calls give it
   * @param command the command line
   * @param state how it is doing
   */
  public record Background(int item, String name, String command, Task state) {}

  /**
   * A sub-agent, how deep it sits (0 for one the session started), and where its first ancestor
   * stands in the session's transcript. Value type.
   */
  public record Placed(Session.SubAgent agent, int depth, int item) {}

  /**
   * A command the session ran. Value type.
   *
   * @param item where its call stands in the transcript
   * @param command the command line
   * @param state how the call ended, or that it runs
   */
  public record Command(int item, String command, Session.ToolState state) {}

  /**
   * A file the session changed. Value type.
   *
   * @param path its path, as the session names it
   * @param added how many lines it added
   * @param removed how many lines it removed
   * @param created whether the session made it
   * @param deleted whether the session deleted it
   */
  public record Changed(String path, int added, int removed, boolean created, boolean deleted) {}

  /** The tools that run a command line: this application's agent's, Claude Code's, Codex's. */
  private static final List<String> SHELLS = List.of("execute", "Bash", "shell", "exec_command");

  private static final Pattern CLAUDE_ID = Pattern.compile("with ID: ([\\w-]+)");
  private static final Pattern MOVED =
      Pattern.compile("^The user moved it to the background as ([\\w-]+)");

  /** Every sub-agent of {@code s}, depth first, each followed by its own. */
  public static List<Placed> agents(Session s) {
    var out = new ArrayList<Placed>();
    var items = s.items();
    for (int at = 0; at < items.size(); at++) {
      if (items.get(at) instanceof Session.SubAgent a) {
        out.add(new Placed(a, 0, at));
        walk(a.session(), 1, at, out);
      }
    }
    return out;
  }

  private static void walk(Session s, int depth, int item, List<Placed> out) {
    for (var a : s.agents()) {
      out.add(new Placed(a, depth, item));
      walk(a.session(), depth + 1, item, out);
    }
  }

  /**
   * How many of {@code agents} work and how many ended, each kind named once: "2 running · 1 done".
   */
  public static String tally(List<Session.SubAgent> agents) {
    var parts = new ArrayList<String>();
    for (var state : Session.AgentState.values()) {
      long n = agents.stream().filter(a -> a.state() == state).count();
      if (n > 0) {
        parts.add(
            n
                + " "
                + switch (state) {
                  case RUNNING -> "running";
                  case WAITING -> "asking";
                  case BACKGROUND -> "in the background";
                  case DONE -> "done";
                  case FAILED -> "failed";
                  case STOPPED -> "stopped";
                });
      }
    }
    return String.join(" · ", parts);
  }

  /** The command lines {@code items} ran, newest first. */
  public static List<Command> commands(List<Session.Item> items) {
    var out = new ArrayList<Command>();
    for (int at = items.size() - 1; at >= 0; at--) {
      if (items.get(at) instanceof Session.Tool tool && SHELLS.contains(tool.name())) {
        out.add(new Command(at, text(input(tool), "command"), tool.state()));
      }
    }
    return out;
  }

  /**
   * The commands {@code items} left running in the background, newest first, where the first {@code
   * from} items were read back from disk: what they left running ended with the app that ran them.
   * A name started again is its newest start.
   */
  public static List<Background> background(List<Session.Item> items, int from) {
    var tasks = new LinkedHashMap<String, Background>();
    var starts = new HashMap<String, Integer>();
    for (int at = 0; at < items.size(); at++) {
      if (!(items.get(at) instanceof Session.Tool tool)
          || tool.state() == Session.ToolState.DENIED) {
        continue;
      }
      var input = input(tool);
      switch (tool.name()) {
        case "start_background" -> {
          var name =
              input
                  .flatMap(o -> o.text("name"))
                  .map(String::strip)
                  .filter(n -> !n.isEmpty())
                  .orElse("background");
          var started =
              tool.state() == Session.ToolState.FAILED || tool.output().startsWith("Error:")
                  ? Task.FAILED
                  : read(tool.output()).orElse(Task.RUNNING);
          tasks.remove(name);
          tasks.put(name, new Background(at, name, text(input, "command"), started));
          starts.put(name, at);
        }
        case "execute", "Bash" -> {
          var name = started(tool, input);
          if (name.isPresent()) {
            tasks.remove(name.get());
            tasks.put(
                name.get(), new Background(at, name.get(), text(input, "command"), Task.RUNNING));
            starts.put(name.get(), at);
          }
        }
        case "read_background",
            "stop_background",
            "BashOutput",
            "TaskOutput",
            "KillShell",
            "KillBash",
            "TaskStop" -> {
          if (tool.state() != Session.ToolState.DONE) {
            continue;
          }
          var name =
              input
                  .flatMap(o ->
                      o.text("name")
                          .or(() -> o.text("shell_id"))
                          .or(() -> o.text("bash_id"))
                          .or(() -> o.text("task_id")))
                  .map(String::strip)
                  .orElse("");
          var task = tasks.get(name);
          if (task == null) {
            continue;
          }
          var next =
              switch (tool.name()) {
                case "KillShell", "KillBash", "TaskStop" -> Optional.of(Task.STOPPED);
                case "stop_background" ->
                    tool.output().contains("has ended already")
                        ? Optional.of(Task.ENDED)
                        : Optional.of(read(tool.output()).orElse(Task.STOPPED));
                default -> read(tool.output());
              };
          next.ifPresent(
              s -> tasks.put(name, new Background(task.item(), name, task.command(), s)));
        }
        default -> {}
      }
    }
    var out = new ArrayList<Background>(tasks.size());
    for (var task : tasks.values()) {
      out.add(
          task.state() == Task.RUNNING && starts.getOrDefault(task.name(), 0) < from
              ? new Background(task.item(), task.name(), task.command(), Task.ENDED)
              : task);
    }
    return out.reversed();
  }

  /** The files {@code s} changed, in path order, with the lines each added and removed. */
  public static List<Changed> changes(Session s) {
    var out = new ArrayList<Changed>();
    for (var path : new TreeSet<>(s.changes().keySet())) {
      FileChange c = s.changes().get(path);
      var counts = ChangeCounts.of(c);
      out.add(new Changed(c.path(), counts.added(), counts.removed(), c.created(), c.deleted()));
    }
    return out;
  }

  /**
   * What the setup hands a run of this application's agent, by kind, each kind's names in order;
   * kinds with none left out.
   */
  public static Map<Item.Kind, List<String>> customize(List<Effective.Entry> effective) {
    var out = new EnumMap<Item.Kind, List<String>>(Item.Kind.class);
    for (var kind : Item.Kind.values()) {
      var names =
          effective.stream()
              .filter(e -> e.item().kind() == kind)
              .map(e -> e.item().name())
              .distinct()
              .sorted()
              .toList();
      if (!names.isEmpty()) {
        out.put(kind, names);
      }
    }
    return out;
  }

  /** How many items {@link #customize} names in all. */
  public static int count(Map<Item.Kind, List<String>> customize) {
    return customize.values().stream().mapToInt(List::size).sum();
  }

  /**
   * The name an {@code execute} or {@code Bash} call left running gets: Claude Code's id, or the
   * name the user's move gave it; empty for one that ran in the foreground.
   */
  private static Optional<String> started(Session.Tool tool, Optional<Json.Obj> input) {
    var moved = MOVED.matcher(tool.output());
    if (moved.find()) {
      return Optional.of(moved.group(1));
    }
    if (!input.flatMap(o -> o.text("run_in_background")).orElse("").equals("true")) {
      return Optional.empty();
    }
    var id = CLAUDE_ID.matcher(tool.output());
    return Optional.of(id.find() ? id.group(1) : tool.call());
  }

  /** What a read or a stop of a command says of it, or empty when it says nothing of its state. */
  static Optional<Task> read(String output) {
    var head = output.lines().findFirst().orElse("");
    if (head.contains(" is ended with exit code")
        || output.contains("<status>completed</status>")
        || output.contains("<status>failed</status>")) {
      return Optional.of(Task.ENDED);
    }
    if (head.contains(" is stopped") || output.contains("<status>killed</status>")) {
      return Optional.of(Task.STOPPED);
    }
    if (head.contains(" is did not start")) {
      return Optional.of(Task.FAILED);
    }
    if (head.contains(" is running")
        || head.contains(" is starting")
        || output.contains("<status>running</status>")) {
      return Optional.of(Task.RUNNING);
    }
    return Optional.empty();
  }

  private static Optional<Json.Obj> input(Session.Tool tool) {
    return Json.object(tool.input());
  }

  private static String text(Optional<Json.Obj> input, String key) {
    return input.flatMap(o -> o.text(key)).orElse("");
  }
}
