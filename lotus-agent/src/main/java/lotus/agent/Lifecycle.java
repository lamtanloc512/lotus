package lotus.agent;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Claude Code's lifecycle hooks as Lotuspad's own agent runs them (ADR 0102): commands a settings
 * file names under {@code hooks}, per event ({@link Event}), each group with a {@code matcher} on
 * the tool's name, each command with an optional {@code timeout} in seconds. A command gets the
 * event as JSON on its standard input ({@link #input}); its exit code and output say what happens
 * ({@link #reply}): 2 blocks, JSON on standard output carries a decision ({@code allow}, {@code
 * deny}, {@code ask}) and context for the model. Lotuspad's tools are named as Claude Code names
 * its own ({@link #toolName}, {@link #toolInput}), so a hook written for Claude Code matches and
 * reads the same fields. Pure: texts in, values out; running a command is the shell's.
 *
 * <p>Laws ({@code LifecycleLawsTest}): {@code parse(render(cs))} is {@code cs} grouped by event in
 * {@link Event}'s order; {@link Reply#combine} is associative with {@link Reply#EMPTY} its
 * identity, and a deny in any reply is the combined decision; {@link #lotusInput} undoes {@link
 * #toolInput}; a matcher of only name characters matches exactly the names it lists.
 */
public final class Lifecycle {

  private Lifecycle() {}

  /** The events a hook runs on. */
  public enum Event {
    /** Before a tool runs: may allow, deny or ask about it, or change its input. */
    PRE_TOOL_USE("PreToolUse", true, Duration.ofSeconds(600)),
    /** After a tool ran: may give the model feedback on its result. */
    POST_TOOL_USE("PostToolUse", true, Duration.ofSeconds(600)),
    /** Before the user's request goes to the model: may block it or add context. */
    USER_PROMPT_SUBMIT("UserPromptSubmit", false, Duration.ofSeconds(30)),
    /** When a session's first request starts: may add context. */
    SESSION_START("SessionStart", false, Duration.ofSeconds(600)),
    /** When the agent would end its turn: may have it go on. */
    STOP("Stop", false, Duration.ofSeconds(600));

    private final String title;
    private final boolean tools;
    private final Duration timeout;

    Event(String title, boolean tools, Duration timeout) {
      this.title = title;
      this.tools = tools;
      this.timeout = timeout;
    }

    /** Its name in a settings file and on the hook's input: {@code PreToolUse}. */
    public String title() {
      return title;
    }

    /** Whether its matcher is on a tool's name. */
    public boolean tools() {
      return tools;
    }

    /** How long a command may take when it names no timeout. */
    public Duration timeout() {
      return timeout;
    }

    /** The event named {@code title} in a settings file. */
    public static Optional<Event> named(String title) {
      for (var e : values()) {
        if (e.title.equals(title)) {
          return Optional.of(e);
        }
      }
      return Optional.empty();
    }
  }

  /**
   * One hook command.
   *
   * @param event when it runs
   * @param matcher which tool names (or, for {@code SessionStart}, sources) it runs for; {@code ""}
   *     for all
   * @param command the shell command line
   * @param timeout seconds it may take, or 0 for the event's default
   */
  public record Command(Event event, String matcher, String command, int timeout) {
    public Command {
      Objects.requireNonNull(event, "event");
      Objects.requireNonNull(matcher, "matcher");
      Objects.requireNonNull(command, "command");
      if (command.isBlank()) {
        throw new IllegalArgumentException("a hook needs a command");
      }
      if (timeout < 0) {
        throw new IllegalArgumentException("a hook's timeout is not negative, got " + timeout);
      }
    }

    /** It as one line, the name of its setup item: {@code PreToolUse(Bash) ./check.sh}. */
    public String name() {
      return event.title()
          + (matcher.isBlank() || matcher.strip().equals("*") ? "" : "(" + matcher.strip() + ")")
          + " "
          + command.strip();
    }

    /** How long it may take. */
    public Duration limit() {
      return timeout == 0 ? event.timeout() : Duration.ofSeconds(timeout);
    }
  }

  /** What a settings file names: the commands, and what could not be read. */
  public record Read(List<Command> commands, List<String> problems) {
    public Read {
      commands = List.copyOf(commands);
      problems = List.copyOf(problems);
    }
  }

  /** The hooks of {@code settings}, the text of a Claude Code settings file or Lotuspad's own. */
  public static Read parse(String settings) {
    if (settings.isBlank()) {
      return new Read(List.of(), List.of());
    }
    var root = Json.object(settings);
    if (root.isEmpty()) {
      return new Read(List.of(), List.of("not a JSON object"));
    }
    var out = new ArrayList<Command>();
    var problems = new ArrayList<String>();
    if (!(root.get().get("hooks").orElse(new Json.Obj(Map.of())) instanceof Json.Obj hooks)) {
      return new Read(List.of(), List.of("hooks: not an object"));
    }
    hooks
        .fields()
        .forEach((title, groups) -> {
          var event = Event.named(title);
          if (event.isEmpty()) {
            problems.add("hooks." + title + ": not an event Lotuspad runs");
            return;
          }
          if (!(groups instanceof Json.Arr(var items))) {
            problems.add("hooks." + title + ": not a list");
            return;
          }
          for (var g : items) {
            if (!(g instanceof Json.Obj group)) {
              problems.add("hooks." + title + ": a group is not an object");
              continue;
            }
            var matcher = group.text("matcher").orElse("");
            for (var h : group.array("hooks")) {
              if (!(h instanceof Json.Obj hook)) {
                continue;
              }
              var type = hook.text("type").orElse("command");
              var command = hook.text("command").orElse("");
              if (!type.equals("command")) {
                problems.add("hooks." + title + ": a \"" + type + "\" hook is not run by Lotuspad");
              } else if (command.isBlank()) {
                problems.add("hooks." + title + ": a hook needs a \"command\"");
              } else {
                out.add(new Command(event.get(), matcher, command, seconds(hook.get("timeout"))));
              }
            }
          }
        });
    return new Read(out, problems);
  }

  private static int seconds(Optional<Json> timeout) {
    if (timeout.orElse(null) instanceof Json.Num(var text)) {
      try {
        return (int) Math.max(0, Math.min(86_400, Math.round(Double.parseDouble(text))));
      } catch (NumberFormatException e) {
        return 0;
      }
    }
    return 0;
  }

  /** {@code commands} as the {@code hooks} member of a settings file, one group per command. */
  public static Json.Obj hooks(List<Command> commands) {
    var events = new LinkedHashMap<String, Json>();
    for (var e : Event.values()) {
      var groups = new ArrayList<Json>();
      for (var c : commands) {
        if (c.event() != e) {
          continue;
        }
        var hook = new LinkedHashMap<String, Json>();
        hook.put("type", new Json.Str("command"));
        hook.put("command", new Json.Str(c.command()));
        if (c.timeout() > 0) {
          hook.put("timeout", new Json.Num(Integer.toString(c.timeout())));
        }
        var group = new LinkedHashMap<String, Json>();
        if (!c.matcher().isEmpty()) {
          group.put("matcher", new Json.Str(c.matcher()));
        }
        group.put("hooks", new Json.Arr(List.of(new Json.Obj(hook))));
        groups.add(new Json.Obj(group));
      }
      if (!groups.isEmpty()) {
        events.put(e.title(), new Json.Arr(groups));
      }
    }
    return new Json.Obj(events);
  }

  /** {@code commands} as a settings file {@link #parse} reads. */
  public static String render(List<Command> commands) {
    return new Json.Obj(Map.of("hooks", hooks(commands))).render();
  }

  /**
   * {@code settings} with {@code command} added to its hooks, the rest as it was; empty when it is
   * not a JSON object, or its {@code hooks} is not one.
   */
  public static Optional<String> put(String settings, Command command) {
    var read = parse(settings);
    if (read.commands().contains(command)) {
      return Optional.of(settings);
    }
    return edit(settings, c -> false, List.of(command));
  }

  /**
   * {@code settings} without the command hooks {@code drop} picks and with {@code add} after the
   * rest; every other hook (a {@code prompt} or {@code http} one, say) and member stays as written.
   * Empty when it is not a JSON object, or its {@code hooks} is not one.
   */
  public static Optional<String> edit(String settings, Predicate<Command> drop, List<Command> add) {
    var root = settings.isBlank() ? Optional.of(new Json.Obj(Map.of())) : Json.object(settings);
    if (root.isEmpty()
        || root.get().get("hooks").filter(h -> !(h instanceof Json.Obj)).isPresent()) {
      return Optional.empty();
    }
    var events = new LinkedHashMap<String, Json>();
    if (root.get().get("hooks").orElse(null) instanceof Json.Obj hooks) {
      hooks
          .fields()
          .forEach((title, groups) -> {
            var event = Event.named(title);
            if (event.isEmpty() || !(groups instanceof Json.Arr(var items))) {
              events.put(title, groups);
              return;
            }
            var kept = new ArrayList<Json>();
            for (var g : items) {
              if (!(g instanceof Json.Obj group)) {
                kept.add(g);
                continue;
              }
              var matcher = group.text("matcher").orElse("");
              var left = new ArrayList<Json>();
              for (var h : group.array("hooks")) {
                if (h instanceof Json.Obj hook
                    && hook.text("type").orElse("command").equals("command")
                    && !hook.text("command").orElse("").isBlank()
                    && drop.test(
                        new Command(
                            event.get(),
                            matcher,
                            hook.text("command").orElseThrow(),
                            seconds(hook.get("timeout"))))) {
                  continue;
                }
                left.add(h);
              }
              if (!left.isEmpty()) {
                var fields = new LinkedHashMap<>(group.fields());
                fields.put("hooks", new Json.Arr(left));
                kept.add(new Json.Obj(fields));
              }
            }
            if (!kept.isEmpty()) {
              events.put(title, new Json.Arr(kept));
            }
          });
    }
    hooks(add)
        .fields()
        .forEach((title, groups) -> {
          var all = new ArrayList<Json>();
          if (events.get(title) instanceof Json.Arr(var items)) {
            all.addAll(items);
          }
          all.addAll(((Json.Arr) groups).items());
          events.put(title, new Json.Arr(all));
        });
    var fields = new LinkedHashMap<>(root.get().fields());
    if (events.isEmpty()) {
      fields.remove("hooks");
    } else {
      fields.put("hooks", new Json.Obj(events));
    }
    return Optional.of(new Json.Obj(fields).render() + "\n");
  }

  private static final Pattern NAMES = Pattern.compile("[A-Za-z0-9_\\- ,|]*");

  /**
   * Whether {@code matcher} matches {@code name}, as Claude Code reads a matcher: {@code ""} or
   * {@code *} matches all; one of only letters, digits, {@code _}, {@code -}, spaces, {@code ,} and
   * {@code |} is a list of exact names; any other is a regular expression found anywhere in the
   * name (one that does not compile matches nothing).
   */
  public static boolean matches(String matcher, String name) {
    var m = matcher.strip();
    if (m.isEmpty() || m.equals("*")) {
      return true;
    }
    if (NAMES.matcher(m).matches()) {
      for (var part : m.split("[|,]")) {
        if (part.strip().equals(name)) {
          return true;
        }
      }
      return false;
    }
    try {
      return Pattern.compile(m).matcher(name).find();
    } catch (PatternSyntaxException e) {
      return false;
    }
  }

  /** The commands of {@code all} that run on {@code event} for {@code subject}, in order. */
  public static List<Command> select(List<Command> all, Event event, String subject) {
    var out = new ArrayList<Command>();
    for (var c : all) {
      if (c.event() == event
          && (event == Event.USER_PROMPT_SUBMIT
              || event == Event.STOP
              || matches(c.matcher(), subject))) {
        out.add(c);
      }
    }
    return out;
  }

  /**
   * One of Lotuspad's tools as Claude Code: its name there, and its input's fields renamed.
   *
   * @param name Claude Code's name
   * @param fields Lotuspad's field names to Claude Code's
   * @param paths Claude Code's fields that hold a path, absolute there and relative here
   */
  private record Tool(String name, Map<String, String> fields, List<String> paths) {}

  private static final Map<String, Tool> TOOLS =
      Map.ofEntries(
          Map.entry("execute", new Tool("Bash", Map.of(), List.of())),
          Map.entry("start_background", new Tool("Bash", Map.of(), List.of())),
          Map.entry("execute_outside_sandbox", new Tool("Bash", Map.of(), List.of())),
          Map.entry(
              "read_file", new Tool("Read", Map.of("path", "file_path"), List.of("file_path"))),
          Map.entry(
              "write_file", new Tool("Write", Map.of("path", "file_path"), List.of("file_path"))),
          Map.entry(
              "edit_file", new Tool("Edit", Map.of("path", "file_path"), List.of("file_path"))),
          Map.entry(
              "multi_edit",
              new Tool("MultiEdit", Map.of("path", "file_path"), List.of("file_path"))),
          Map.entry(
              "notebook_edit",
              new Tool("NotebookEdit", Map.of("path", "notebook_path"), List.of("notebook_path"))),
          Map.entry("list_files", new Tool("LS", Map.of(), List.of("path"))),
          Map.entry("glob_files", new Tool("Glob", Map.of(), List.of())),
          Map.entry("grep_files", new Tool("Grep", Map.of(), List.of())),
          Map.entry("web_fetch", new Tool("WebFetch", Map.of(), List.of())),
          Map.entry("web_search", new Tool("WebSearch", Map.of(), List.of())),
          Map.entry("todo_write", new Tool("TodoWrite", Map.of(), List.of())),
          Map.entry("task", new Tool("Task", Map.of(), List.of())),
          Map.entry("skill", new Tool("Skill", Map.of(), List.of())));

  /** The flag Claude Code's {@code Bash} input carries for each of Lotuspad's command tools. */
  private static final Map<String, String> BASH_FLAGS =
      Map.of(
          "start_background",
          "run_in_background",
          "execute_outside_sandbox",
          "dangerouslyDisableSandbox");

  /**
   * Claude Code's name for Lotuspad's tool {@code name}: {@code Bash} for {@code execute}, {@code
   * mcp__server__tool} for a tool of the MCP server {@code server} names, else {@code name}.
   */
  public static String toolName(String name, Function<String, Optional<String>> server) {
    var tool = TOOLS.get(name);
    if (tool != null) {
      return tool.name();
    }
    return server.apply(name).map(s -> "mcp__" + s + "__" + name).orElse(name);
  }

  /**
   * {@code input}, a call of Lotuspad's tool {@code name}, as Claude Code's tool takes it: fields
   * renamed ({@code path} is {@code file_path}), paths made absolute against {@code root}, a
   * command's timeout in milliseconds, and {@code run_in_background} or {@code
   * dangerouslyDisableSandbox} set for the command tools that mean it.
   */
  public static Map<String, Object> toolInput(String name, Map<String, Object> input, Path root) {
    var tool = TOOLS.get(name);
    if (tool == null) {
      return input;
    }
    var out = new LinkedHashMap<String, Object>();
    input.forEach((k, v) -> {
      var key = tool.fields().getOrDefault(k, k);
      if (tool.paths().contains(key) && v instanceof String path && !path.isEmpty()) {
        out.put(key, root.resolve(path).normalize().toString());
      } else if (tool.name().equals("Bash") && k.equals("timeout") && v instanceof Number n) {
        out.put(key, n.longValue() * 1000);
      } else {
        out.put(key, v);
      }
    });
    var flag = BASH_FLAGS.get(name);
    if (flag != null) {
      out.put(flag, true);
    }
    return out;
  }

  /**
   * {@code input}, written as Claude Code's tool takes it, as Lotuspad's tool {@code name} takes
   * it: {@link #toolInput} undone. A path outside {@code root} stays absolute.
   */
  public static Map<String, Object> lotusInput(String name, Map<String, Object> input, Path root) {
    var tool = TOOLS.get(name);
    if (tool == null) {
      return input;
    }
    var back = new LinkedHashMap<String, String>();
    tool.fields().forEach((k, v) -> back.put(v, k));
    var flag = BASH_FLAGS.get(name);
    var out = new LinkedHashMap<String, Object>();
    input.forEach((k, v) -> {
      if (k.equals(flag)) {
        return;
      }
      var key = back.getOrDefault(k, k);
      if (tool.paths().contains(k) && v instanceof String path && !path.isEmpty()) {
        var p = Path.of(path).normalize();
        out.put(key, p.startsWith(root) ? root.relativize(p).toString().replace('\\', '/') : path);
      } else if (tool.name().equals("Bash") && k.equals("timeout") && v instanceof Number n) {
        out.put(key, (int) Math.max(1, n.longValue() / 1000));
      } else {
        out.put(key, v);
      }
    });
    return out;
  }

  /**
   * Where a hook runs, the fields every event's input has.
   *
   * @param session the session's id
   * @param transcript the file the session is kept in, or {@code ""}
   * @param cwd the project folder
   * @param mode the permission mode, as Claude Code names it
   */
  public record Context(String session, String transcript, Path cwd, String mode) {
    public Context {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(transcript, "transcript");
      Objects.requireNonNull(cwd, "cwd");
      Objects.requireNonNull(mode, "mode");
    }
  }

  /** Claude Code's name for {@code mode}. */
  public static String mode(Session.Mode mode) {
    return switch (mode) {
      case ASK -> "default";
      case ACCEPT_EDITS -> "acceptEdits";
      case PLAN -> "plan";
      case AUTO -> "bypassPermissions";
    };
  }

  /**
   * The JSON a command of {@code event} reads on its standard input: the context and {@code
   * fields}.
   */
  public static String input(Event event, Context context, Map<String, Object> fields) {
    var out = new LinkedHashMap<String, Object>();
    out.put("session_id", context.session());
    out.put("transcript_path", context.transcript());
    out.put("cwd", context.cwd().toString());
    out.put("permission_mode", context.mode());
    out.put("hook_event_name", event.title());
    out.putAll(fields);
    return json(out).render();
  }

  /** {@code value}, a tree of maps, lists, strings, numbers, booleans and nulls, as JSON. */
  public static Json json(Object value) {
    return switch (value) {
      case null -> new Json.Null();
      case Json j -> j;
      case String s -> new Json.Str(s);
      case Boolean b -> new Json.Bool(b);
      case Integer i -> new Json.Num(Integer.toString(i));
      case Long l -> new Json.Num(Long.toString(l));
      case Number n when Double.isFinite(n.doubleValue()) -> new Json.Num(n.toString());
      case Number n -> new Json.Null();
      case Map<?, ?> m -> {
        var fields = new LinkedHashMap<String, Json>();
        m.forEach((k, v) -> fields.put(String.valueOf(k), json(v)));
        yield new Json.Obj(fields);
      }
      case List<?> l -> new Json.Arr(l.stream().map(Lifecycle::json).toList());
      default -> new Json.Str(value.toString());
    };
  }

  /** {@code value} as plain Java: maps, lists, strings, longs or doubles, booleans, nulls. */
  public static Object plain(Json value) {
    return switch (value) {
      case Json.Null n -> null;
      case Json.Str(var s) -> s;
      case Json.Bool(var b) -> b;
      case Json.Num(var text) -> number(text);
      case Json.Obj(var fields) -> {
        var out = new LinkedHashMap<String, Object>();
        fields.forEach((k, v) -> out.put(k, plain(v)));
        yield out;
      }
      case Json.Arr(var items) -> {
        var out = new ArrayList<Object>();
        items.forEach(i -> out.add(plain(i)));
        yield out;
      }
    };
  }

  private static Object number(String text) {
    try {
      return Long.parseLong(text);
    } catch (NumberFormatException e) {
      return Double.parseDouble(text);
    }
  }

  /** What hooks decide of what they ran for, strongest last: a deny wins over all. */
  public enum Decision {
    /** Nothing: the usual way goes on. */
    NONE,
    /** Let it go on without asking. */
    ALLOW,
    /** Ask the user. */
    ASK,
    /** Refuse it: a tool call is not run, a request not sent, a stop not made. */
    DENY
  }

  /**
   * What hooks said: a decision with its reasons, context for the model, lines for the user, and
   * whether the agent must stop. A monoid ({@link #combine}, {@link #EMPTY}).
   *
   * @param decision the strongest decision
   * @param reasons why, in order: for a deny, what the model (or, for a request, the user) is told
   * @param context what the model is told beside, in order
   * @param shown what the session shows the user, in order
   * @param halt whether the agent must stop now ({@code "continue": false})
   * @param haltReason the first reason given for stopping, or {@code ""}
   * @param input the first input a hook gave the tool instead, as JSON, or {@code ""}
   */
  public record Reply(
      Decision decision,
      List<String> reasons,
      List<String> context,
      List<String> shown,
      boolean halt,
      String haltReason,
      String input) {

    /** No hook said anything. */
    public static final Reply EMPTY =
        new Reply(Decision.NONE, List.of(), List.of(), List.of(), false, "", "");

    public Reply {
      Objects.requireNonNull(decision, "decision");
      reasons = List.copyOf(reasons);
      context = List.copyOf(context);
      shown = List.copyOf(shown);
      Objects.requireNonNull(haltReason, "haltReason");
      Objects.requireNonNull(input, "input");
    }

    /**
     * This, then {@code that}: the stronger decision, both lists in order, the first of the rest.
     */
    public Reply combine(Reply that) {
      if (that.equals(EMPTY)) {
        return this;
      }
      if (equals(EMPTY)) {
        return that;
      }
      return new Reply(
          decision.compareTo(that.decision) >= 0 ? decision : that.decision,
          concat(reasons, that.reasons),
          concat(context, that.context),
          concat(shown, that.shown),
          halt || that.halt,
          haltReason.isEmpty() ? that.haltReason : haltReason,
          input.isEmpty() ? that.input : input);
    }

    /** The replies in order, combined. */
    public static Reply of(List<Reply> replies) {
      var out = EMPTY;
      for (var r : replies) {
        out = out.combine(r);
      }
      return out;
    }

    /** The reasons as one text, or {@code fallback} when there are none. */
    public String reason(String fallback) {
      return reasons.isEmpty() ? fallback : String.join("\n", reasons);
    }

    private static List<String> concat(List<String> a, List<String> b) {
      if (b.isEmpty()) {
        return a;
      }
      if (a.isEmpty()) {
        return b;
      }
      var out = new ArrayList<>(a);
      out.addAll(b);
      return out;
    }
  }

  /**
   * What one command of {@code event} said, as Claude Code reads it.
   *
   * <ul>
   *   <li>Exit 2 blocks: a tool call, a request or a stop is refused with the standard error as the
   *       reason; after a tool ran, the standard error goes to the model; at a session's start it
   *       is shown to the user.
   *   <li>A JSON object on standard output decides, whatever the exit code but 2: {@code continue},
   *       {@code stopReason}, {@code systemMessage}, {@code decision} and {@code reason}, and
   *       {@code hookSpecificOutput} with {@code permissionDecision}, {@code
   *       permissionDecisionReason}, {@code updatedInput} and {@code additionalContext}.
   *   <li>Plain text with exit 0 is context for the model on {@code UserPromptSubmit} and {@code
   *       SessionStart}, and nothing elsewhere.
   *   <li>Any other exit, a timeout or JSON that does not read is an error shown to the user; it
   *       decides nothing.
   * </ul>
   *
   * @param label the event and its subject, as the session shows it: {@code PreToolUse:Bash}
   * @param exit the exit code, or -1 when it did not end in time or could not start
   * @param error what went wrong when it did not end in time or could not start, else {@code ""}
   */
  public static Reply reply(
      Event event,
      String label,
      String command,
      int exit,
      String stdout,
      String stderr,
      String error) {
    var tag = "[" + command.strip() + "]";
    if (!error.isEmpty()) {
      return shown(label + " hook error: " + tag + ": " + error);
    }
    var err = stderr.strip();
    if (exit == 2) {
      var reason = err.isEmpty() ? "No reason given" : err;
      return switch (event) {
        case PRE_TOOL_USE, USER_PROMPT_SUBMIT, STOP ->
            new Reply(
                Decision.DENY,
                List.of(label + " hook error: " + tag + ": " + reason),
                List.of(),
                List.of(label + " hook error: " + tag + ": " + reason),
                false,
                "",
                "");
        case POST_TOOL_USE ->
            new Reply(
                Decision.NONE,
                List.of(),
                List.of(label + " hook feedback: " + tag + ": " + reason),
                List.of(label + " hook feedback: " + tag + ": " + reason),
                false,
                "",
                "");
        case SESSION_START -> shown(label + " hook error: " + tag + ": " + reason);
      };
    }
    var out = stdout.strip();
    if (out.startsWith("{")) {
      var json = Json.object(out);
      if (json.isPresent()) {
        return fields(event, label, json.get());
      }
      return shown(label + " hook error: " + tag + ": JSON output does not read");
    }
    if (exit != 0) {
      return shown(
          label
              + " hook error: "
              + tag
              + ": "
              + (err.isEmpty() ? "exit code " + exit : err.lines().findFirst().orElse(err)));
    }
    if (!out.isEmpty() && (event == Event.USER_PROMPT_SUBMIT || event == Event.SESSION_START)) {
      return new Reply(Decision.NONE, List.of(), List.of(out), List.of(), false, "", "");
    }
    return Reply.EMPTY;
  }

  private static Reply shown(String line) {
    return new Reply(Decision.NONE, List.of(), List.of(), List.of(line), false, "", "");
  }

  private static Reply fields(Event event, String label, Json.Obj o) {
    var decision = Decision.NONE;
    var reasons = new ArrayList<String>();
    var context = new ArrayList<String>();
    var shown = new ArrayList<String>();
    boolean halt = o.get("continue").orElse(null) instanceof Json.Bool(var go) && !go;
    var haltReason = o.text("stopReason").orElse("");
    o.text("systemMessage").filter(s -> !s.isBlank()).ifPresent(shown::add);
    var top = o.text("decision").orElse("");
    var reason = o.text("reason").orElse("");
    if (top.equals("block")) {
      if (event == Event.POST_TOOL_USE) {
        context.add(label + " hook feedback: " + (reason.isEmpty() ? "blocked" : reason));
      } else if (event != Event.SESSION_START) {
        decision = Decision.DENY;
        reasons.add(reason.isEmpty() ? label + " hook blocked it" : reason);
      }
    } else if (top.equals("approve") && event == Event.PRE_TOOL_USE) {
      decision = Decision.ALLOW;
      if (!reason.isEmpty()) {
        reasons.add(reason);
      }
    }
    var input = "";
    if (o.get("hookSpecificOutput").orElse(null) instanceof Json.Obj specific) {
      specific
          .text("additionalContext")
          .filter(s -> !s.isBlank())
          .ifPresent(c -> context.add(c.strip()));
      if (event == Event.PRE_TOOL_USE) {
        var said =
            switch (specific.text("permissionDecision").orElse("")) {
              case "allow" -> Decision.ALLOW;
              case "ask" -> Decision.ASK;
              case "deny" -> Decision.DENY;
              default -> Decision.NONE;
            };
        if (said.compareTo(decision) > 0) {
          decision = said;
        }
        specific.text("permissionDecisionReason").filter(s -> !s.isBlank()).ifPresent(reasons::add);
        if (specific.get("updatedInput").orElse(null) instanceof Json.Obj updated) {
          input = updated.render();
        }
      }
    }
    return new Reply(decision, reasons, context, shown, halt, haltReason, input);
  }
}
