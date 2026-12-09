package lotus.agent.scope;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import lotus.agent.AgentEvent;
import lotus.agent.AtomicFile;
import lotus.agent.CellEdit;
import lotus.agent.Hooks;
import lotus.agent.Permissions;
import lotus.agent.Sandbox;
import lotus.agent.Todo;

/**
 * The coding agent's tools, working directly in one project folder: read, list, find and search
 * files, write and edit them, and run shell commands there. Every write reports the file's text
 * before and after to the session that asked for it, so the app can show what changed. Paths are
 * relative to the folder; none may leave it.
 *
 * <p>Engine (OOP): holds the folder and the per-session listeners; its methods run on AgentScope's
 * tool threads.
 */
public final class ProjectTools {

  /** Folders not worth searching: build output and dependencies. */
  private static final Set<String> SKIPPED =
      Set.of(
          ".git",
          "node_modules",
          "target",
          "build",
          "dist",
          ".gradle",
          ".idea",
          "out",
          ".venv",
          "__pycache__");

  /**
   * The most characters one read_file gives, about 12,000 tokens; the result says where to read on.
   */
  static final int MAX_READ = 50_000;

  /** The most matches one grep_files gives, and the most characters they take. */
  static final int MAX_MATCHES = 200;

  static final int MAX_MATCH_CHARS = 20_000;
  private static final int MAX_OUTPUT = 30_000;

  private static final ObjectMapper SHOWN = new ObjectMapper();

  /** The most cells whose preview waits for its call to run. */
  private static final int MAX_PREVIEWED = 256;

  /**
   * The bytes of a command's output kept from its end, the end of a background command's included.
   */
  static final int MAX_CAPTURED = 1 << 20;

  private static final int MAX_LIST = 500;

  private final Path root;
  private final Map<String, Consumer<AgentEvent>> listeners = new ConcurrentHashMap<>();
  private volatile Checks checks = Checks.NONE;

  /** The most problems an edit's result lists. */
  static final int MAX_PROBLEMS = 20;

  ProjectTools(Path root) {
    this(root, null);
  }

  /**
   * Tools in {@code root} whose running commands the user may move to {@code background} ({@link
   * #detach}).
   */
  ProjectTools(Path root, BackgroundTools background) {
    this.root = root.toAbsolutePath().normalize();
    this.background = background;
  }

  /** Where a command the user moves to the background goes on running; none when it cannot. */
  private final BackgroundTools background;

  /**
   * The flag each session's running {@code execute} reads to leave its command running and answer
   * at once.
   */
  private final Map<String, AtomicBoolean> detaching = new ConcurrentHashMap<>();

  /**
   * Moves the command session {@code sessionId}'s {@code execute} is running to the background: it
   * goes on running under a name {@code read_background} and {@code stop_background} know, and the
   * call answers now with its output so far. {@code false} when no command runs for the session, or
   * there is no background to take it.
   */
  boolean detach(String sessionId) {
    var flag = detaching.get(sessionId);
    if (flag == null) {
      return false;
    }
    flag.set(true);
    return true;
  }

  /**
   * The folder whose {@link Harness#EVICTED} folder holds the tool results taken out of the
   * context; or none.
   */
  private volatile Path workspace;

  /**
   * Lets {@code read_file} read the results the agent's harness takes out of the context into
   * {@code workspace}.
   */
  void evictedTo(Path workspace) {
    this.workspace = workspace.toAbsolutePath().normalize();
  }

  /**
   * The file an evicted result was written to, for the path its notice gives ({@code
   * large_tool_results/...}); nothing for any other path, for a path that leaves that folder, or
   * when the project has a file by that path, which wins.
   */
  Optional<Path> evicted(String path) {
    var folder = workspace;
    if (folder == null || path == null) {
      return Optional.empty();
    }
    var rel = path.strip().replace('\\', '/');
    while (rel.startsWith("./")) {
      rel = rel.substring(2);
    }
    if (!rel.startsWith(Harness.EVICTED + "/") || Files.exists(root.resolve(rel).normalize())) {
      return Optional.empty();
    }
    var file = folder.resolve(rel).normalize();
    return file.startsWith(folder.resolve(Harness.EVICTED)) ? Optional.of(file) : Optional.empty();
  }

  /** The instruction files each session (by its model's name) has been given, by folder. */
  private final Map<String, Set<Path>> given = new ConcurrentHashMap<>();

  /** The most characters of one nested instructions file, cut after a whole line with a notice. */
  static final int MAX_RULES = 16_000;

  /**
   * The instructions of the folders between {@code file} and the project's top that this session
   * has not been given yet: each folder's AGENTS.md, or its CLAUDE.md when it has none, nearest
   * last, as a paragraph for the tool's result; {@code ""} when there are none. The top folder's
   * own file is in the prompt already.
   */
  String rules(RuntimeContext ctx, Path file) {
    var key = ctx == null || ctx.getSessionId() == null ? "" : ctx.getSessionId();
    var seen = given.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet());
    var found = new ArrayList<Path>();
    for (var dir = file.getParent();
        dir != null && dir.startsWith(root) && !dir.equals(root);
        dir = dir.getParent()) {
      for (var name : List.of("AGENTS.md", "CLAUDE.md")) {
        var rules = dir.resolve(name);
        if (Files.isRegularFile(rules)) {
          if (seen.add(dir)) {
            found.add(rules);
          }
          break;
        }
      }
    }
    var out = new StringBuilder();
    for (var rules : found.reversed()) { // outer folders first
      try {
        var text = Files.readString(rules, StandardCharsets.UTF_8);
        var cut = Cut.of(text, MAX_RULES);
        if (!cut.whole()) {
          text = cut.kept() + cut.notice(relative(rules));
        }
        if (!text.isBlank()) {
          out.append("\n\nInstructions for ")
              .append(relative(rules.getParent()))
              .append("/ (from ")
              .append(relative(rules))
              .append("), which apply to work in that folder:\n")
              .append(text.strip());
        }
      } catch (IOException e) {
        // unreadable: as if absent
      }
    }
    return out.toString();
  }

  /**
   * Asks {@code c} what the language servers say of a file after each edit, and for the diagnostics
   * tool.
   */
  void checks(Checks c) {
    checks = Objects.requireNonNull(c, "c");
  }

  private volatile List<Hooks.Hook> hooks = List.of();

  /** Runs {@code list} after each edit of a file they match. */
  void hooks(List<Hooks.Hook> list) {
    hooks = List.copyOf(list);
  }

  /**
   * After an edit that left {@code text} in {@code file}: the user's hooks for it run (a formatter
   * may change the file, which is reported as a change of its own), then the language server is
   * asked; a paragraph for the edit's result, or {@code ""}.
   */
  private String afterEdit(RuntimeContext ctx, Path file, String text) {
    var commands = Hooks.commandsFor(hooks, relative(file));
    if (commands.isEmpty()) {
      return problemsAfter(file, text);
    }
    var out = new StringBuilder();
    for (var command : commands) {
      try {
        var result = run(null, command, 60, false);
        var failed = !result.startsWith("Exit code 0");
        out.append("\nRan the hook ").append(command).append(failed ? ": " + result.strip() : "");
      } catch (IOException e) {
        out.append("\nThe hook ").append(command).append(" could not run: ").append(e.getMessage());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
    var now = text;
    try {
      now = readOrEmpty(file);
    } catch (IOException e) {
      // as the edit left it
    }
    report(ctx, file, text, now); // what the hooks changed
    return out + problemsAfter(file, now);
  }

  /**
   * What the running language server says of {@code file} now, as a paragraph for an edit's result,
   * or "".
   */
  private String problemsAfter(Path file, String text) {
    try {
      return checks
          .problems(file, text, false)
          .filter(p -> !p.isEmpty())
          .map(p -> "\nThe language server reports:\n" + list(p))
          .orElse("");
    } catch (RuntimeException e) {
      return ""; // a server that fails says nothing
    }
  }

  private static String list(List<String> problems) {
    var shown = problems.size() > MAX_PROBLEMS ? problems.subList(0, MAX_PROBLEMS) : problems;
    return String.join("\n", shown)
        + (problems.size() > MAX_PROBLEMS
            ? "\n... and " + (problems.size() - MAX_PROBLEMS) + " more"
            : "");
  }

  @Tool(
      converter = PlainText.class,
      name = "diagnostics",
      readOnly = true,
      description =
          "The problems (errors, warnings) the project's language server reports for a file, as the"
              + " editor shows them. Use it after changes to check them; the result of every edit"
              + " lists them too when a server already runs for the file.")
  public String diagnostics(
      @ToolParam(name = "path", description = "File path, relative to the project") String path)
      throws IOException {
    var file = resolve(path);
    if (!Files.isRegularFile(file)) {
      return "Error: no file " + path;
    }
    var text = Files.readString(file, StandardCharsets.UTF_8);
    try {
      return checks
          .problems(file, text, true)
          .map(p -> p.isEmpty() ? "No problems reported for " + path + "." : list(p))
          .orElse("No language server checks " + path + ".");
    } catch (RuntimeException e) {
      return "Error: the language server failed: " + e.getMessage();
    }
  }

  /** Where writes of session {@code sessionId} are reported, while it runs. */
  void listen(String sessionId, Consumer<AgentEvent> listener) {
    listeners.put(sessionId, listener);
  }

  /** Where session {@code sessionId}'s events go while it runs, if it runs. */
  Optional<Consumer<AgentEvent>> listener(String sessionId) {
    return Optional.ofNullable(listeners.get(sessionId));
  }

  void unlisten(String sessionId) {
    listeners.remove(sessionId);
  }

  /** {@code path} inside the folder. */
  Path resolve(String path) {
    Objects.requireNonNull(path, "path");
    var p =
        root.resolve(
                path.startsWith("/") && path.startsWith(root.toString())
                    ? root.relativize(Path.of(path)).toString()
                    : path)
            .normalize();
    if (!p.startsWith(root) || !inside(p)) {
      throw new IllegalArgumentException("outside the project folder: " + path);
    }
    return p;
  }

  /**
   * Whether {@code p}, once every symbolic link on its way is followed, is inside the folder's real
   * path. A path that does not exist yet is judged by its nearest existing parent; a link that
   * leads nowhere is outside.
   */
  boolean inside(Path p) {
    try {
      var real = root.toRealPath();
      var at = p;
      while (at != null && !Files.exists(at, LinkOption.NOFOLLOW_LINKS)) {
        at = at.getParent();
      }
      return at != null && at.toRealPath().startsWith(real);
    } catch (IOException e) {
      return false;
    }
  }

  private String relative(Path p) {
    return root.relativize(p).toString().replace('\\', '/');
  }

  private void report(RuntimeContext ctx, Path file, String before, String after) {
    var listener =
        ctx == null || ctx.getSessionId() == null ? null : listeners.get(ctx.getSessionId());
    if (listener != null && !before.equals(after)) {
      listener.accept(new AgentEvent.FileChanged(relative(file), before, after));
    }
  }

  private static String readOrEmpty(Path file) throws IOException {
    return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
  }

  @Tool(
      converter = PlainText.class,
      name = "read_file",
      readOnly = true,
      description =
          "Read a text file in the project. Returns its lines"
              + " numbered from 1. Use offset and limit (in lines) for long files. A Jupyter"
              + " notebook (.ipynb) comes as its cells instead: each with its index (from 0), id,"
              + " type, source and outputs as text; offset and limit then count cells, offset from"
              + " 0.")
  public String readFile(
      RuntimeContext ctx,
      @ToolParam(name = "path", description = "File path, relative to the project") String path,
      @ToolParam(name = "offset", description = "First line to read, from 1", required = false)
          Integer offset,
      @ToolParam(name = "limit", description = "How many lines to read", required = false)
          Integer limit)
      throws IOException {
    var outside = evicted(path);
    var file = outside.orElseGet(() -> resolve(path));
    if (!Files.isRegularFile(file)) {
      return "Error: no file " + path;
    }
    if (Notebook.is(path)) {
      var shown =
          Notebook.render(
              Files.readString(file, StandardCharsets.UTF_8),
              offset == null ? 0 : offset,
              limit == null ? Integer.MAX_VALUE : limit,
              MAX_READ);
      if (shown.isPresent()) {
        return shown.get() + (outside.isPresent() ? "" : rules(ctx, file));
      }
    }
    var lines = Files.readAllLines(file, StandardCharsets.UTF_8);
    int from = Math.max(1, offset == null ? 1 : offset);
    int to = Math.min(lines.size(), limit == null ? lines.size() : from - 1 + Math.max(0, limit));
    var out = new StringBuilder();
    int last = from - 1;
    for (int i = from; i <= to; i++) {
      var line = String.format("%6d\t", i) + lines.get(i - 1) + "\n";
      if (out.length() + line.length() > MAX_READ && i > from) {
        break;
      }
      out.append(line);
      last = i;
    }
    if (last < lines.size()) {
      out.append("[Lines ")
          .append(from)
          .append('-')
          .append(last)
          .append(" of ")
          .append(lines.size())
          .append(" shown. Read on with offset ")
          .append(last + 1)
          .append(".]\n");
    }
    return (out.isEmpty() ? "(empty file)" : out.toString())
        + (outside.isPresent() ? "" : rules(ctx, file));
  }

  @Tool(
      converter = PlainText.class,
      name = "list_files",
      readOnly = true,
      description = "List a folder of the project: its folders (ending" + " in /) and files.")
  public String listFiles(
      @ToolParam(
              name = "path",
              description = "Folder, relative to the project; . for the top",
              required = false)
          String path)
      throws IOException {
    var dir = resolve(path == null || path.isBlank() ? "." : path);
    if (!Files.isDirectory(dir)) {
      return "Error: no folder " + path;
    }
    try (var entries = Files.list(dir)) {
      var names =
          entries
              .map(p -> p.getFileName() + (Files.isDirectory(p) ? "/" : ""))
              .sorted()
              .limit(MAX_LIST)
              .toList();
      return names.isEmpty() ? "(empty folder)" : String.join("\n", names);
    }
  }

  @Tool(
      converter = PlainText.class,
      name = "glob_files",
      readOnly = true,
      description =
          "Find files in the project by a glob pattern, such"
              + " as **/*.java or src/**/Test*.kt. Skips build output and dependencies.")
  public String globFiles(@ToolParam(name = "pattern", description = "Glob pattern") String pattern)
      throws IOException {
    var matcher = FileSystems.getDefault().getPathMatcher("glob:" + pattern);
    var found = new ArrayList<String>();
    walk(p -> {
      var rel = root.relativize(p);
      if (matcher.matches(rel) || matcher.matches(rel.getFileName())) {
        found.add(relative(p));
      }
      return found.size() < MAX_LIST;
    });
    return found.isEmpty() ? "No files match " + pattern : String.join("\n", found);
  }

  @Tool(
      converter = PlainText.class,
      name = "grep_files",
      readOnly = true,
      description =
          "Search the project's text files for a regular"
              + " expression. Returns path:line: text for each match.")
  public String grepFiles(
      @ToolParam(name = "pattern", description = "Java regular expression") String pattern,
      @ToolParam(
              name = "glob",
              description = "Only files matching this glob, such as *.java",
              required = false)
          String glob)
      throws IOException {
    var regex = Pattern.compile(pattern);
    var matcher =
        glob == null || glob.isBlank()
            ? null
            : FileSystems.getDefault().getPathMatcher("glob:" + glob);
    var out = new ArrayList<String>();
    var size = new int[1];
    walk(p -> {
      var rel = root.relativize(p);
      if (matcher != null && !matcher.matches(rel) && !matcher.matches(rel.getFileName())) {
        return true;
      }
      try {
        if (Files.size(p) > 2_000_000) {
          return true;
        }
        var lines = Files.readAllLines(p, StandardCharsets.UTF_8);
        for (int i = 0;
            i < lines.size() && size[0] < MAX_MATCH_CHARS && out.size() < MAX_MATCHES;
            i++) {
          if (regex.matcher(lines.get(i)).find()) {
            var line = relative(p) + ":" + (i + 1) + ": " + clip(lines.get(i).strip());
            out.add(line);
            size[0] += line.length() + 1;
          }
        }
      } catch (IOException | RuntimeException e) {
        // binary or unreadable: skip
      }
      return size[0] < MAX_MATCH_CHARS && out.size() < MAX_MATCHES;
    });
    if (out.isEmpty()) {
      return "No matches for " + pattern;
    }
    var shown = String.join("\n", out);
    return size[0] < MAX_MATCH_CHARS && out.size() < MAX_MATCHES
        ? shown
        : shown
            + "\n[Stopped at "
            + out.size()
            + " matches. Narrow the pattern, or give a glob or a folder.]";
  }

  @Tool(
      converter = PlainText.class,
      name = "todo_write",
      readOnly = true,
      description =
          "Set your plan for the user's request: the whole list of steps, one per line, each"
              + " starting with [ ] to do, [~] in progress (one at a time) or [x] done. Call it at"
              + " the start of a task of three steps or more, and again whenever a step starts or"
              + " ends. Before your final answer, review each step and send the full updated plan,"
              + " keeping unfinished steps open. The user sees the list.")
  public String todoWrite(
      RuntimeContext ctx,
      @ToolParam(
              name = "todos",
              description =
                  "The steps, one per line, such as"
                      + " \"[x] Read the parser\\n[~] Fix the off-by-one\\n[ ] Add a test\"")
          String todos) {
    var plan = Todo.parse(todos == null ? "" : todos);
    var listener =
        ctx == null || ctx.getSessionId() == null ? null : listeners.get(ctx.getSessionId());
    if (listener != null) {
      listener.accept(new AgentEvent.Todos(plan));
    }
    long done = plan.stream().filter(t -> t.state() == Todo.State.DONE).count();
    return plan.isEmpty()
        ? "The plan is empty."
        : "Plan set: " + done + " of " + plan.size() + " steps done.";
  }

  @Tool(
      converter = PlainText.class,
      name = "write_file",
      description =
          "Create or overwrite a file in the project with the given content, creating folders as"
              + " needed. Prefer edit_file or multi_edit for changes to an existing file.")
  public String writeFile(
      RuntimeContext ctx,
      @ToolParam(name = "path", description = "File path, relative to the project") String path,
      @ToolParam(name = "content", description = "The whole new content") String content)
      throws IOException {
    var file = resolve(path);
    var before = readOrEmpty(file);
    Files.createDirectories(file.getParent());
    AtomicFile.writeString(file, content);
    report(ctx, file, before, content);
    return (before.isEmpty() ? "Created " : "Wrote ")
        + relative(file)
        + afterEdit(ctx, file, content)
        + rules(ctx, file);
  }

  @Tool(
      converter = PlainText.class,
      name = "edit_file",
      description =
          "Replace exact text in a file of the project. old_string must occur exactly once unless"
              + " replace_all is true; include enough surrounding lines to make it unique.")
  public String editFile(
      RuntimeContext ctx,
      @ToolParam(name = "path", description = "File path, relative to the project") String path,
      @ToolParam(name = "old_string", description = "Exact text to replace") String oldString,
      @ToolParam(name = "new_string", description = "Replacement text") String newString,
      @ToolParam(name = "replace_all", description = "Replace every occurrence", required = false)
          Boolean replaceAll)
      throws IOException {
    var file = resolve(path);
    if (!Files.isRegularFile(file)) {
      return "Error: no file " + path;
    }
    var before = Files.readString(file, StandardCharsets.UTF_8);
    int count = TextEdits.occurrences(before, oldString);
    if (count == 0) {
      return "Error: old_string not found in " + path;
    }
    if (count > 1 && !Boolean.TRUE.equals(replaceAll)) {
      return "Error: old_string occurs "
          + count
          + " times in "
          + path
          + "; add context or set replace_all";
    }
    var after =
        Boolean.TRUE.equals(replaceAll)
            ? before.replace(oldString, newString)
            : before.substring(0, before.indexOf(oldString))
                + newString
                + before.substring(before.indexOf(oldString) + oldString.length());
    AtomicFile.writeString(file, after);
    report(ctx, file, before, after);
    return "Edited "
        + relative(file)
        + " ("
        + (Boolean.TRUE.equals(replaceAll) ? count : 1)
        + " replacement(s))"
        + afterEdit(ctx, file, after)
        + rules(ctx, file);
  }

  @Tool(
      converter = PlainText.class,
      name = "multi_edit",
      description =
          "Make several exact text replacements in one file of the project, in order: each edit"
              + " applies to the text the edits before it made. All or nothing: if any edit fails,"
              + " the file is not changed and the error names the edit. Each old_string must occur"
              + " exactly once unless its replace_all is true.")
  public String multiEdit(
      RuntimeContext ctx,
      @ToolParam(name = "path", description = "File path, relative to the project") String path,
      @ToolParam(name = "edits", description = "The replacements, in order; at least one")
          List<Edit> edits)
      throws IOException {
    var file = resolve(path);
    if (!Files.isRegularFile(file)) {
      return "Error: no file " + path;
    }
    var before = Files.readString(file, StandardCharsets.UTF_8);
    var applied = TextEdits.apply(before, edits == null ? List.of() : edits);
    return switch (applied) {
      case TextEdits.Applied.Failed(int edit, String reason) when edit == 0 -> "Error: " + reason;
      case TextEdits.Applied.Failed(int edit, String reason) ->
          "Error: edit "
              + edit
              + " of "
              + edits.size()
              + " failed in "
              + path
              + ": "
              + reason
              + "; no edit was applied";
      case TextEdits.Applied.Done(String after, int replacements) -> {
        AtomicFile.writeString(file, after);
        report(ctx, file, before, after);
        yield "Edited "
            + relative(file)
            + " ("
            + edits.size()
            + " edit(s), "
            + replacements
            + " replacement(s))"
            + afterEdit(ctx, file, after)
            + rules(ctx, file);
      }
    };
  }

  @Tool(
      converter = PlainText.class,
      name = "notebook_edit",
      description =
          "Edit one cell of a Jupyter notebook (.ipynb) in the project: replace its source, insert"
              + " a new cell, or delete one. Name the cell by cell_id or by index (from 0, as"
              + " read_file shows them); insert puts the new cell after the named one, or first"
              + " when none is named. Only that cell changes in the file; the rest keeps its"
              + " formatting and metadata. Outputs are kept as they are; run the notebook to"
              + " renew them.")
  public String notebookEdit(
      RuntimeContext ctx,
      @ToolParam(name = "path", description = "The notebook's path, relative to the project")
          String path,
      @ToolParam(
              name = "edit_mode",
              description = "replace (default), insert or delete",
              required = false)
          String editMode,
      @ToolParam(name = "cell_id", description = "The cell's id", required = false) String cellId,
      @ToolParam(name = "index", description = "The cell's index, from 0", required = false)
          Integer index,
      @ToolParam(
              name = "cell_type",
              description = "code, markdown or raw; needed to insert, optional to replace",
              required = false)
          String cellType,
      @ToolParam(
              name = "new_source",
              description = "The cell's whole new source; not used to delete",
              required = false)
          String newSource)
      throws IOException {
    if (!Notebook.is(path)) {
      return "Error: " + path + " is not a notebook (.ipynb); use edit_file";
    }
    var file = resolve(path);
    if (!Files.isRegularFile(file)) {
      return "Error: no file " + path;
    }
    var mode = CellEdit.named(editMode);
    var ref = cellRef(cellId, index);
    var type = Notebook.Kind.named(cellType);
    if (cellType != null && !cellType.isBlank() && type.isEmpty()) {
      return "Error: cell_type must be code, markdown or raw, not " + cellType;
    }
    var before = Files.readString(file, StandardCharsets.UTF_8);
    var stale =
        mode.isEmpty() ? Optional.<String>empty() : ref.flatMap(r -> changed(file, r, before));
    if (stale.isPresent()) {
      return "Error: " + stale.get() + " in " + path;
    }
    var source = newSource == null ? "" : newSource;
    var edited =
        mode.isEmpty()
            ? new Notebook.Edited.Failed(
                "edit_mode must be replace, insert or delete, not " + editMode)
            : switch (mode.get()) {
              case REPLACE ->
                  ref.isEmpty()
                      ? new Notebook.Edited.Failed("name the cell to replace by cell_id or index")
                      : Notebook.replace(before, ref.get(), type, source, newId(before));
              case INSERT ->
                  type.isEmpty()
                      ? new Notebook.Edited.Failed("cell_type is needed to insert a cell")
                      : Notebook.insert(before, ref, type.get(), source, newId(before));
              case DELETE ->
                  ref.isEmpty()
                      ? new Notebook.Edited.Failed("name the cell to delete by cell_id or index")
                      : Notebook.delete(before, ref.get());
            };
    return switch (edited) {
      case Notebook.Edited.Failed(var reason) -> "Error: " + reason + " in " + path;
      case Notebook.Edited.Done(var after, var at, var id) -> {
        AtomicFile.writeString(file, after);
        report(ctx, file, before, after);
        var verb =
            switch (mode.get()) {
              case INSERT -> "Inserted";
              case DELETE -> "Deleted";
              case REPLACE -> "Replaced";
            };
        yield verb
            + " cell "
            + at
            + (id.isEmpty() ? "" : " (id " + id + ")")
            + " in "
            + relative(file)
            + afterEdit(ctx, file, after)
            + rules(ctx, file);
      }
    };
  }

  private static Optional<Notebook.Ref> cellRef(String cellId, Integer index) {
    return cellId != null && !cellId.isBlank()
        ? Optional.of(new Notebook.Ref.Id(cellId.strip()))
        : Optional.ofNullable(index).map(Notebook.Ref.At::new);
  }

  /**
   * {@code call} as the chat shows it: a {@code notebook_edit} call loses any {@link CellEdit#CELL}
   * and {@link CellEdit#OLD_SOURCE} the model sent and gets them from the notebook as it is now;
   * any other call, or one whose input is not a JSON object, is returned as it is. The cell it
   * names is remembered, and the call is refused when it runs if that cell is no longer the same
   * ({@link #changed}).
   */
  AgentEvent.ToolCall shown(AgentEvent.ToolCall call) {
    if (!"notebook_edit".equals(call.name())) {
      return call;
    }
    try {
      if (!(SHOWN.readTree(call.input()) instanceof ObjectNode in)) {
        return call;
      }
      var path = in.path("path").asText("");
      var file = resolve(path);
      var mode = CellEdit.named(in.path("edit_mode").asText(null));
      var ref = cellRef(in.path("cell_id").asText(null), number(in.path("index")));
      in.remove(List.of(CellEdit.CELL, CellEdit.OLD_SOURCE));
      var stripped = new AgentEvent.ToolCall(call.call(), call.name(), in.toString(), call.path());
      if (!Notebook.is(path) || mode.isEmpty() || !Files.isRegularFile(file)) {
        return stripped;
      }
      var text = Files.readString(file, StandardCharsets.UTF_8);
      var preview =
          Notebook.preview(
              text, mode.get(), ref, Notebook.Kind.named(in.path("cell_type").asText(null)));
      if (preview.isEmpty()) {
        return stripped;
      }
      ref.flatMap(r -> Notebook.seen(text, r)).ifPresent(seen -> previewed(file, ref.get(), seen));
      return new AgentEvent.ToolCall(
          call.call(),
          call.name(),
          CellEdit.shown(in.toString(), preview.get().cell(), preview.get().before()),
          call.path());
    } catch (IOException | RuntimeException e) {
      return call;
    }
  }

  private record Target(Path file, Notebook.Ref ref) {}

  private final Map<Target, List<Notebook.Seen>> previewed =
      new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Target, List<Notebook.Seen>> eldest) {
          return size() > MAX_PREVIEWED;
        }
      };

  private void previewed(Path file, Notebook.Ref ref, Notebook.Seen seen) {
    synchronized (previewed) {
      previewed.computeIfAbsent(new Target(file, ref), t -> new ArrayList<>()).add(seen);
    }
  }

  /**
   * Why the cell {@code ref} names in {@code text} is not the one a card showed: empty when no card
   * showed it or one showed it as it is now (that card's preview is then spent); else the oldest
   * card's preview is spent and the reason given. Calls of one step all end before the first runs,
   * so an earlier call can move or rewrite the cell a later card named.
   */
  private Optional<String> changed(Path file, Notebook.Ref ref, String text) {
    var now = Notebook.seen(text, ref);
    synchronized (previewed) {
      var target = new Target(file, ref);
      var seen = previewed.get(target);
      if (seen == null || seen.isEmpty()) {
        return Optional.empty();
      }
      boolean same = now.isPresent() && seen.remove(now.get());
      var shown = same ? null : seen.removeFirst();
      if (seen.isEmpty()) {
        previewed.remove(target);
      }
      if (same) {
        return Optional.empty();
      }
      var named =
          switch (ref) {
            case Notebook.Ref.At(int index) -> "the cell at index " + index;
            case Notebook.Ref.Id(String id) -> "cell " + id;
          };
      return Optional.of(
          named
              + " is not the cell this call was shown with"
              + (shown.id().isEmpty() ? "" : " (id " + shown.id() + ")")
              + ": an earlier edit moved or changed it, so nothing was written. Read the notebook"
              + " again and name the cell anew");
    }
  }

  private static Integer number(JsonNode n) {
    if (n.isIntegralNumber() && n.canConvertToInt()) {
      return n.intValue();
    }
    try {
      return n.isTextual() ? Integer.valueOf(n.asText().strip()) : null;
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** A cell id of eight hex digits no cell of {@code text} has. */
  private static String newId(String text) {
    while (true) {
      var id = HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextInt());
      if (!text.contains("\"" + id + "\"")) {
        return id;
      }
    }
  }

  /**
   * One replacement of {@code multi_edit}: {@code old_string} must occur once unless {@code
   * replace_all} is true. The component names match the tool's JSON parameters.
   */
  public record Edit(String old_string, String new_string, Boolean replace_all) {}

  /** What each command line runs as: in the sandbox while it is on (ADR 0103). */
  private volatile UnaryOperator<List<String>> sandbox = UnaryOperator.identity();

  /** Runs each of the agent's command lines as {@code wrap} makes it. */
  void sandbox(UnaryOperator<List<String>> wrap) {
    sandbox = Objects.requireNonNull(wrap, "wrap");
  }

  /** What each command is given besides this process's environment (its {@code PATH}, say). */
  private volatile Map<String, String> environment = Map.of();

  /**
   * Gives each command {@code env} besides this process's own environment: the search path the app
   * started with, so a command finds the programs a terminal finds even when this process's
   * inherited {@code PATH} is the stale one a desktop launch inherits.
   */
  void environment(Map<String, String> env) {
    environment = Map.copyOf(env);
  }

  /** The tool that runs a command outside the sandbox, always asked about. */
  static final String OUTSIDE = Permissions.OUTSIDE_SANDBOX;

  @Tool(
      converter = PlainText.class,
      name = "execute",
      description =
          "Run a shell command in the project folder (bash on macOS and Linux, cmd on Windows) and"
              + " return its output and exit code. For builds, tests, git and the like. It may run"
              + " in a sandbox that lets it write only in the project, the temporary folders and the"
              + " build caches (~/.m2, ~/.gradle, ~/.npm, ~/.cache and the like), hides the user's"
              + " keys, and may cut the network.")
  public String execute(
      RuntimeContext ctx,
      @ToolParam(name = "command", description = "The command line") String command,
      @ToolParam(
              name = "timeout",
              description = "Seconds before it is stopped (default 120)",
              required = false)
          Integer timeout)
      throws IOException, InterruptedException {
    return run(ctx, command, timeout, true);
  }

  @Tool(
      converter = PlainText.class,
      name = OUTSIDE,
      description =
          "Run a shell command as execute does, but outside the sandbox, with the user's full"
              + " rights. Only when execute failed because the sandbox refused it (a write outside"
              + " the project, a key, the network). The user is always asked first; say why it"
              + " needs to run outside.")
  public String executeOutsideSandbox(
      RuntimeContext ctx,
      @ToolParam(name = "command", description = "The command line") String command,
      @ToolParam(name = "reason", description = "Why it must run outside the sandbox")
          String reason,
      @ToolParam(
              name = "timeout",
              description = "Seconds before it is stopped (default 120)",
              required = false)
          Integer timeout)
      throws IOException, InterruptedException {
    return run(ctx, command, timeout, false);
  }

  /** What a sandboxed command's result says when the sandbox may have refused it. */
  static final String REFUSED =
      "\nThe sandbox may have refused this: commands may write only in the project, the"
          + " temporary folders and the build caches, cannot read the user's keys, and may have no"
          + " network. If it must"
          + " run outside, call "
          + OUTSIDE
          + " with the same command and the reason; the user is asked first.";

  private String run(RuntimeContext ctx, String command, Integer timeout, boolean sandboxed)
      throws IOException, InterruptedException {
    var listener =
        ctx == null || ctx.getSessionId() == null ? null : listeners.get(ctx.getSessionId());
    var snapshot =
        listener == null
            ? null
            : FolderSnapshot.take(root); // what the command changes is shown too
    var plain = Shell.of(command);
    var line = sandboxed ? sandbox.apply(plain) : plain;
    boolean boxed = !line.equals(plain);
    var pb = new ProcessBuilder(line).directory(root.toFile()).redirectErrorStream(true);
    pb.environment().putAll(environment);
    var process = pb.start();
    var output = new Captured(MAX_OUTPUT, MAX_CAPTURED);
    var reader =
        Thread.ofVirtual()
            .start(() -> {
              try (var in = process.getInputStream()) {
                in.transferTo(output);
              } catch (IOException e) {
                // the process ended
              }
            });
    var key = ctx == null ? null : ctx.getSessionId();
    var detach = new AtomicBoolean();
    if (key != null && background != null) {
      detaching.put(key, detach);
    }
    long deadline =
        System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout == null ? 120 : Math.max(1, timeout));
    boolean finished;
    try {
      do {
        finished = process.waitFor(100, TimeUnit.MILLISECONDS);
      } while (!finished && !detach.get() && System.nanoTime() < deadline);
    } finally {
      if (key != null) {
        detaching.remove(key, detach);
      }
    }
    if (!finished && detach.get()) {
      var name = background.adopt(process, output);
      var sofar = output.text();
      if (sofar.length() > MAX_OUTPUT) {
        sofar = "…" + sofar.substring(sofar.length() - MAX_OUTPUT);
      }
      return "The user moved it to the background as "
          + name
          + "; it goes on running. Read it with"
          + " read_background and stop it with stop_background.\nOutput so far:\n"
          + sofar;
    }
    if (!finished) {
      process.descendants().forEach(ProcessHandle::destroyForcibly);
      process.destroyForcibly();
    }
    reader.join(2000);
    var text = output.text();
    if (text.length() > MAX_OUTPUT) {
      text =
          text.substring(0, MAX_OUTPUT / 2)
              + "\n... ("
              + (text.length() - MAX_OUTPUT)
              + " characters cut; "
              + output.size()
              + " bytes printed) ...\n"
              + text.substring(text.length() - MAX_OUTPUT / 2);
    }
    var note = "";
    if (snapshot != null) {
      var changes = snapshot.since();
      changes.files().forEach(listener);
      note = changes.note().isEmpty() ? "" : "\n" + changes.note();
    }
    var refused =
        boxed && finished && process.exitValue() != 0 && Sandbox.refused(text) ? REFUSED : "";
    return (finished ? "Exit code " + process.exitValue() : "Stopped after the timeout")
        + "\n"
        + text
        + note
        + refused;
  }

  /** A matched line cut to 300 characters, so one minified file cannot fill the result. */
  static String clip(String line) {
    return line.length() <= 300 ? line : line.substring(0, 300) + "…";
  }

  /**
   * Visits the folder's files, skipping build output and hidden folders, while {@code visit} says
   * go on.
   */
  private void walk(Predicate<Path> visit) throws IOException {
    Files.walkFileTree(
        root,
        new SimpleFileVisitor<>() {
          @Override
          public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            var name = dir.getFileName() == null ? "" : dir.getFileName().toString();
            return !dir.equals(root) && (SKIPPED.contains(name) || name.startsWith("."))
                ? FileVisitResult.SKIP_SUBTREE
                : FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            if (attrs.isSymbolicLink() && !inside(file)) {
              return FileVisitResult.CONTINUE;
            }
            return visit.test(file) ? FileVisitResult.CONTINUE : FileVisitResult.TERMINATE;
          }

          @Override
          public FileVisitResult visitFileFailed(Path file, IOException e) {
            return FileVisitResult.CONTINUE;
          }
        });
  }
}
