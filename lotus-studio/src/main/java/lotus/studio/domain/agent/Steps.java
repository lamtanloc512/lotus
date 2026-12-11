package lotus.studio.domain.agent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import lotus.agent.Questions;
import lotus.agent.Session;

/**
 * A transcript as the conversation reads it: prose with, between the prose, the steps the agent
 * took folded into one line each ("Ran 4 commands, read README.md"). Pure functions on values;
 * nothing here draws.
 *
 * <p>{@link #parts} cuts a session's items into {@link Part}s, a partition (nothing lost, nothing
 * reordered). A run of tool calls, with the thinking between them, is one {@link Group};
 * consecutive sub-agents are one {@link Agents}; every other item (a request, a reply, a notice,
 * the plan, a summary, and a call a sub-agent made, which has a card of its own) is a wall that
 * ends the run and stands alone as a {@link One}. What does not show (a checkpoint, the {@code
 * todo_write} call) joins the run that is open, so it moves nothing.
 *
 * <p>Laws ({@code StepsLawsTest}): the parts, flattened, are the items; a group holds no request,
 * reply, notice, plan or summary; adding an item changes only the newest part, which keeps its key
 * (the call id of the group's first tool), so streaming never re-keys or reopens what is above it.
 */
public final class Steps {

  private Steps() {}

  /** A piece of the transcript, as a view draws it. */
  public sealed interface Part {
    /** The index in the session's items of the part's first item. */
    int first();

    /** The part's items, in order. */
    List<Session.Item> items();

    /** The index in the session's items of the part's last item. */
    default int last() {
      return first() + items().size() - 1;
    }
  }

  /** An item that stands alone. */
  public record One(int first, Session.Item item) implements Part {
    public One {
      Objects.requireNonNull(item, "item");
    }

    @Override
    public List<Session.Item> items() {
      return List.of(item);
    }
  }

  /** A run of tool calls and the thinking between them; it begins with a call. */
  public record Group(int first, List<Session.Item> items) implements Part {
    public Group {
      items = List.copyOf(items);
      if (!(items.getFirst() instanceof Session.Tool t) || role(t) != Role.CALL) {
        throw new IllegalArgumentException("a group begins with a tool call");
      }
    }

    /** The call id of the first tool: what the group is called, whatever is added after it. */
    public String key() {
      return ((Session.Tool) items.getFirst()).call();
    }

    /** The calls that show, in order. */
    public List<Session.Tool> tools() {
      return items.stream()
          .filter(i -> i instanceof Session.Tool t && role(t) == Role.CALL)
          .map(i -> (Session.Tool) i)
          .toList();
    }
  }

  /** Sub-agents started one after another, drawn as one card. */
  public record Agents(int first, List<Session.Item> items) implements Part {
    public Agents {
      items = List.copyOf(items);
      if (!(items.getFirst() instanceof Session.SubAgent)) {
        throw new IllegalArgumentException("a run of sub-agents begins with one");
      }
    }

    /** The sub-agents, in order. */
    public List<Session.SubAgent> agents() {
      return items.stream()
          .filter(i -> i instanceof Session.SubAgent)
          .map(i -> (Session.SubAgent) i)
          .toList();
    }
  }

  /** What an item does to the run that is open. */
  public enum Role {
    /** A tool call that shows: it starts or joins a group. */
    CALL,
    /** A sub-agent: it starts or joins a run of sub-agents. */
    AGENT,
    /** The model's thinking: it joins a group, and stands alone otherwise. */
    THOUGHT,
    /** Kept but never drawn: it joins any run, and stands alone otherwise. */
    SILENT,
    /** Ends the run and stands alone. */
    WALL
  }

  /** What {@code item} does to the run that is open. */
  public static Role role(Session.Item item) {
    return switch (item) {
      case Session.Tool t when t.name().equals("todo_write") -> Role.SILENT;
      case Session.Tool t when t.name().contains("\u203a") ->
          Role.WALL; // a sub-agent's call keeps its card
      case Session.Tool t when t.name().equals(Questions.TOOL) -> Role.WALL;
      case Session.Tool _ -> Role.CALL;
      case Session.SubAgent _ -> Role.AGENT;
      case Session.Thought _ -> Role.THOUGHT;
      case Session.Checkpoint _, Session.Call _ -> Role.SILENT;
      case Session.User _,
          Session.Steer _,
          Session.Reply _,
          Session.Notice _,
          Session.Plan _,
          Session.Summary _ ->
          Role.WALL;
    };
  }

  /** A list of items and its parts, as {@link #parts} last cut it. */
  private record Cut(List<Session.Item> items, List<Part> parts) {}

  /**
   * The lists {@link #parts} cut lately, newest first: a few, for the session shown and the dialogs
   * over it.
   */
  private static final ArrayDeque<Cut> CUTS = new ArrayDeque<>();

  private static final int KEPT_CUTS = 4;

  /**
   * {@code items} cut into parts, oldest first. The parts of a list cut lately are kept: a list
   * that only grew or changed at its end is cut again from the part its first changed item was in,
   * and the parts before it are the same instances, so a long conversation costs only its end.
   */
  public static synchronized List<Part> parts(List<Session.Item> items) {
    Cut best = null;
    int same = 0;
    for (var cut : CUTS) {
      if (cut.items() == items) {
        return cut.parts();
      }
      int n = Math.min(items.size(), cut.items().size());
      int i = 0;
      while (i < n && items.get(i) == cut.items().get(i)) {
        i++;
      }
      if (best == null || i > same) {
        best = cut;
        same = i;
      }
    }
    var parts = new ArrayList<Part>();
    int from = 0;
    if (best != null) {
      for (var part : best.parts()) {
        if (part.last() >= same - 1) {
          break;
        }
        parts.add(part);
        from = part.last() + 1;
      }
    }
    scan(items, from, parts);
    var cut = new Cut(items, List.copyOf(parts));
    if (best != null && same >= best.items().size() - 1) {
      CUTS.remove(best); // the same list a step later: it takes the older one's place
    }
    CUTS.addFirst(cut);
    while (CUTS.size() > KEPT_CUTS) {
      CUTS.removeLast();
    }
    return cut.parts();
  }

  /** {@code items} cut into parts from nothing, keeping nothing: what {@link #parts} must give. */
  public static List<Part> cut(List<Session.Item> items) {
    var parts = new ArrayList<Part>();
    scan(items, 0, parts);
    return List.copyOf(parts);
  }

  /** Cuts {@code items} from {@code start}, a part's first item, into {@code parts}. */
  private static void scan(List<Session.Item> items, int start, List<Part> parts) {
    var run = new ArrayList<Session.Item>();
    Role open =
        Role.WALL; // CALL while a group is open, AGENT while a run of sub-agents is, else WALL
    int from = start;
    for (int i = start; i < items.size(); i++) {
      var item = items.get(i);
      var role = role(item);
      boolean joins =
          switch (role) {
            case CALL -> open == Role.CALL;
            case AGENT -> open == Role.AGENT;
            case THOUGHT -> open == Role.CALL;
            case SILENT -> open != Role.WALL;
            case WALL -> false;
          };
      if (joins) {
        run.add(item);
        continue;
      }
      close(parts, run, open, from);
      run.clear();
      from = i;
      open = role == Role.CALL || role == Role.AGENT ? role : Role.WALL;
      if (open == Role.WALL) {
        parts.add(new One(i, item));
      } else {
        run.add(item);
      }
    }
    close(parts, run, open, from);
  }

  private static void close(List<Part> parts, List<Session.Item> run, Role open, int from) {
    if (!run.isEmpty()) {
      parts.add(open == Role.CALL ? new Group(from, run) : new Agents(from, run));
    }
  }

  /**
   * Whether {@code part} is the agent's process rather than what it said or asked: a group of tool
   * calls, or thinking on its own. A closed turn folds its process away ({@link Agent#turn}).
   */
  public static boolean process(Part part) {
    return part instanceof Group || part instanceof One(var _, Session.Thought _);
  }

  /** Whether an untouched group shows its rows: when a call in it waits for an answer or failed. */
  public static boolean openByDefault(Group group) {
    return group.tools().stream()
        .anyMatch(
            t -> t.state() == Session.ToolState.ASKING || t.state() == Session.ToolState.FAILED);
  }

  /** Whether an untouched row of an open group shows its detail: when its call failed. */
  public static boolean rowOpenByDefault(Session.Tool tool) {
    return tool.state() == Session.ToolState.FAILED;
  }

  // ---- the summary line -------------------------------------------------------------------------

  /**
   * A group's line: what its calls did, counted by kind in the order the kinds first appear, with
   * how many failed and how many were not allowed, which the view shows apart.
   *
   * @param text {@code Ran 4 commands, read README.md}; empty when there are no calls
   * @param failed the calls that ran and failed
   * @param denied the calls that were not allowed
   */
  public record Summary(String text, int failed, int denied) {}

  /** When a call's words stand: it ended, it is at work, or it waits for the user's yes. */
  public enum Tense {
    PAST,
    NOW,
    ASKED;

    /** The tense of one call. */
    public static Tense of(Session.ToolState state) {
      return switch (state) {
        case RUNNING -> NOW;
        case ASKING -> ASKED;
        case DONE, FAILED, DENIED -> PAST;
      };
    }

    /**
     * The tense of calls told as one: asked if one waits for the user, at work if one runs, else
     * past.
     */
    public static Tense of(List<Session.Tool> calls) {
      var states = calls.stream().map(Session.Tool::state).toList();
      return states.contains(Session.ToolState.ASKING)
          ? ASKED
          : states.contains(Session.ToolState.RUNNING) ? NOW : PAST;
    }

    /** The verb in this tense: {@code ran}, {@code running} or {@code run}. */
    public String verb(String past, String now, String asked) {
      return switch (this) {
        case PAST -> past;
        case NOW -> now;
        case ASKED -> asked;
      };
    }
  }

  /** The kind of a call, as the summary groups it: a name for what it did. */
  public static String kind(Session.Tool tool) {
    return switch (tool.name()) {
      case "execute", "execute_outside_sandbox" -> "command";
      case "read_file" -> "read";
      case "list_files" -> "list";
      case "glob_files", "grep_files" -> "search";
      case "edit_file", "multi_edit", "notebook_edit" -> "edit";
      case "write_file" -> "write";
      case "web_fetch" -> "fetch";
      case "web_search" -> "web search";
      default -> "use " + tool.name();
    };
  }

  /**
   * The name a call's row shows for its tool: the agent's file and shell tools by short names
   * ({@code Read}, {@code Edit}, {@code Shell}), any other tool by its own name.
   */
  public static String title(Session.Tool tool) {
    return switch (tool.name()) {
      case "execute", "execute_outside_sandbox" -> "Shell";
      case "read_file" -> "Read";
      case "list_files" -> "List";
      case "glob_files" -> "Glob";
      case "grep_files" -> "Grep";
      case "write_file" -> "Write";
      case "edit_file" -> "Edit";
      case "multi_edit" -> "MultiEdit";
      case "notebook_edit" -> "NotebookEdit";
      case "web_fetch" -> "WebFetch";
      case "web_search" -> "WebSearch";
      default -> tool.name();
    };
  }

  /**
   * {@code tools} in one line, each kind in the tense of its calls ({@link Tense#of(List)}). Pure.
   */
  public static Summary summary(List<Session.Tool> tools) {
    var byKind = new LinkedHashMap<String, List<Session.Tool>>();
    int failed = 0;
    int denied = 0;
    for (var tool : tools) {
      byKind.computeIfAbsent(kind(tool), _ -> new ArrayList<>()).add(tool);
      switch (tool.state()) {
        case FAILED -> failed++;
        case DENIED -> denied++;
        default -> {}
      }
    }
    var phrases = new ArrayList<String>();
    byKind.forEach((kind, calls) -> phrases.add(phrase(kind, calls)));
    var text = String.join(", ", phrases);
    if (!text.isEmpty()) {
      text = text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
    }
    return new Summary(text, failed, denied);
  }

  private static String phrase(String kind, List<Session.Tool> calls) {
    int n = calls.size();
    var t = Tense.of(calls);
    return switch (kind) {
      case "command" ->
          t.verb("ran", "running", "run") + (n == 1 ? " a command" : " " + n + " commands");
      case "read" -> {
        var files = distinct(calls, c -> name(c.path()));
        yield t.verb("read", "reading", "read")
            + " "
            + (files.size() == 1 ? files.getFirst() : files.size() + " files");
      }
      case "list" -> {
        var folders = distinct(calls, c -> c.path().isEmpty() ? "the folder" : name(c.path()));
        yield t.verb("listed", "listing", "list")
            + " "
            + (folders.size() == 1 ? folders.getFirst() : folders.size() + " folders");
      }
      case "search" -> {
        var patterns = distinct(calls, c -> Calls.arg(c.input(), "pattern"));
        yield patterns.size() == 1 && !patterns.getFirst().isBlank()
            ? t.verb("searched", "searching", "search") + " for " + cut(patterns.getFirst())
            : t.verb("searched", "searching", "search")
                + " "
                + patterns.size()
                + (patterns.size() == 1 ? " pattern" : " patterns");
      }
      case "edit" ->
          t.verb("edited", "editing", "edit") + " " + names(distinct(calls, c -> name(c.path())));
      case "write" ->
          t.verb("wrote", "writing", "write") + " " + names(distinct(calls, c -> name(c.path())));
      case "fetch" ->
          t.verb("fetched", "fetching", "fetch")
              + " "
              + names(
                  distinct(
                      calls,
                      c -> {
                        var url = Calls.arg(c.input(), "url");
                        return url.isBlank() ? "a page" : Calls.host(url);
                      }));
      default ->
          t.verb("used", "using", "use")
              + " "
              + calls.getFirst().name()
              + (n == 1 ? "" : " " + n + " times");
    };
  }

  /** One name, two joined by "and", more as the first and a count: {@code Pad.java and 2 more}. */
  public static String names(List<String> names) {
    return switch (names.size()) {
      case 0 -> "nothing";
      case 1 -> names.getFirst();
      case 2 -> names.get(0) + " and " + names.get(1);
      default -> names.getFirst() + " and " + (names.size() - 1) + " more";
    };
  }

  private static List<String> distinct(
      List<Session.Tool> calls, Function<Session.Tool, String> by) {
    var seen = new LinkedHashSet<String>();
    for (var call : calls) {
      seen.add(by.apply(call));
    }
    return List.copyOf(seen);
  }

  private static String name(String path) {
    if (path.isBlank()) {
      return "a file";
    }
    int slash = path.lastIndexOf('/');
    return slash < 0 || slash == path.length() - 1 ? path : path.substring(slash + 1);
  }

  private static String cut(String text) {
    var line = text.strip().lines().findFirst().orElse("");
    return line.length() > 40 ? line.substring(0, 39) + "…" : line;
  }
}
