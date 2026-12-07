package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.Json;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.FontWeight;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * The task runner (task 4.12): the tasks a project declares (package.json scripts, Maven phases,
 * Gradle tasks, make targets, Cargo, Go, Python), picked from a bar and run in a terminal tab
 * through the user's login shell, so they find what a terminal finds. Run Tests runs the project's
 * test task; Rerun Last Task the last one.
 *
 * <p>Finding them is pure ({@link #find}): it reads the text of the build files at the project's
 * top; the files are read in a command.
 */
final class Tasks {

  private Tasks() {}

  /**
   * A task.
   *
   * @param name what the bar shows: {@code npm: build}, {@code mvn: verify}
   * @param source the file that declares it
   * @param line the command line the shell runs
   * @param test whether it runs the tests
   */
  record Task(String name, String source, String line, boolean test) {
    Task {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(source, "source");
      Objects.requireNonNull(line, "line");
    }
  }

  /** The files at a project's top that declare tasks or say how to run them. */
  static final List<String> FILES =
      List.of(
          "package.json",
          "package-lock.json",
          "pnpm-lock.yaml",
          "yarn.lock",
          "bun.lockb",
          "bun.lock",
          "pom.xml",
          "mvnw",
          "build.gradle",
          "build.gradle.kts",
          "gradlew",
          "Makefile",
          "makefile",
          "GNUmakefile",
          "Cargo.toml",
          "go.mod",
          "pyproject.toml",
          "pytest.ini",
          "setup.py");

  /** {@code s} as one shell word: as it is when it is plain, else in single quotes. */
  static String quote(String s) {
    if (!s.isEmpty() && s.matches("[A-Za-z0-9_./:=@%+,-]+")) {
      return s;
    }
    return "'" + s.replace("'", "'\\''") + "'";
  }

  /**
   * The tasks the files in {@code files} (name to text, for those at the project's top) declare, in
   * a stable order: package scripts, Maven, Gradle, make, Cargo, Go, Python. Pure; a file it cannot
   * read gives nothing.
   */
  static List<Task> find(Map<String, String> files) {
    var out = new ArrayList<Task>();
    var pkg = files.get("package.json");
    if (pkg != null) {
      String tool =
          files.containsKey("pnpm-lock.yaml")
              ? "pnpm"
              : files.containsKey("yarn.lock")
                  ? "yarn"
                  : files.containsKey("bun.lockb") || files.containsKey("bun.lock") ? "bun" : "npm";
      Json.object(pkg)
          .flatMap(o -> o.get("scripts"))
          .ifPresent(scripts -> {
            if (scripts instanceof Json.Obj s) {
              for (var name : s.fields().keySet()) {
                out.add(
                    new Task(
                        tool + ": " + name,
                        "package.json",
                        tool + " run " + quote(name),
                        name.equals("test") || name.startsWith("test:")));
              }
            }
          });
    }
    if (files.containsKey("pom.xml")) {
      var mvn = files.containsKey("mvnw") ? "./mvnw" : "mvn";
      for (var phase : List.of("verify", "test", "package", "install", "clean")) {
        out.add(new Task("mvn: " + phase, "pom.xml", mvn + " " + phase, phase.equals("test")));
      }
    }
    if (files.containsKey("build.gradle") || files.containsKey("build.gradle.kts")) {
      var source = files.containsKey("build.gradle") ? "build.gradle" : "build.gradle.kts";
      var gradle = files.containsKey("gradlew") ? "./gradlew" : "gradle";
      for (var task : List.of("build", "test", "check", "run", "clean")) {
        out.add(new Task("gradle: " + task, source, gradle + " " + task, task.equals("test")));
      }
    }
    for (var name : List.of("GNUmakefile", "makefile", "Makefile")) {
      var make = files.get(name);
      if (make != null) {
        for (var target : targets(make)) {
          out.add(
              new Task(
                  "make: " + target,
                  name,
                  "make " + quote(target),
                  target.equals("test") || target.equals("check")));
        }
        break; // make reads the first of these it finds, in this order
      }
    }
    if (files.containsKey("Cargo.toml")) {
      for (var c : List.of("build", "test", "run", "check", "clippy")) {
        out.add(new Task("cargo: " + c, "Cargo.toml", "cargo " + c, c.equals("test")));
      }
    }
    if (files.containsKey("go.mod")) {
      out.add(new Task("go: build", "go.mod", "go build ./...", false));
      out.add(new Task("go: test", "go.mod", "go test ./...", true));
      out.add(new Task("go: vet", "go.mod", "go vet ./...", false));
    }
    if (files.containsKey("pyproject.toml")
        || files.containsKey("pytest.ini")
        || files.containsKey("setup.py")) {
      var source =
          files.containsKey("pyproject.toml")
              ? "pyproject.toml"
              : files.containsKey("pytest.ini") ? "pytest.ini" : "setup.py";
      out.add(new Task("python: pytest", source, "python3 -m pytest", true));
    }
    return List.copyOf(out);
  }

  /**
   * A rule's head: the targets before one or two colons that do not start an assignment ({@code
   * :=}, {@code ::=}).
   */
  private static final Pattern RULE = Pattern.compile("^([^:=#\\s][^:=#]*?)\\s*::?(?![:=])");

  /**
   * The targets a makefile names at the start of a rule, in order, once each: not special targets
   * ({@code .PHONY}), pattern rules ({@code %.o}), variables ({@code X := y}), targets made of
   * variables or recipe lines. Pure.
   */
  static List<String> targets(String makefile) {
    var out = new LinkedHashSet<String>();
    for (var line : makefile.split("\r?\n", -1)) {
      var m = RULE.matcher(line);
      if (!m.find()) {
        continue;
      }
      for (var word : m.group(1).trim().split("\\s+")) {
        if (!word.isEmpty()
            && !word.startsWith(".")
            && !word.contains("%")
            && !word.contains("$")
            && !word.contains("(")) {
          out.add(word);
        }
      }
    }
    return List.copyOf(out);
  }

  /** The task Run Tests runs: the first that runs the tests. */
  static Optional<Task> tests(List<Task> tasks) {
    return tasks.stream().filter(Task::test).findFirst();
  }

  /** The tasks whose name holds every word of {@code query}, ignoring case, in their order. */
  static List<Task> matching(List<Task> tasks, String query) {
    var words = query.toLowerCase(Locale.ROOT).trim().split("\\s+");
    return tasks.stream()
        .filter(t -> {
          var name = (t.name() + " " + t.line()).toLowerCase(Locale.ROOT);
          for (var w : words) {
            if (!name.contains(w)) {
              return false;
            }
          }
          return true;
        })
        .toList();
  }

  /** What runs {@code line} in the user's login shell on {@code platform}. */
  static List<String> command(String line, Map<String, String> env, Platform platform) {
    if (platform == Platform.WINDOWS) {
      return List.of("cmd.exe", "/c", line);
    }
    return List.of(Terminals.shell(env, platform).getFirst(), "-lc", line);
  }

  // ---- messages
  // ------------------------------------------------------------------------------------

  sealed interface Msg extends Pad.Msg permits Show, Found, Pick, First, RunTests, RerunLast {}

  /** Show the bar of tasks (and read them again). */
  record Show() implements Msg {}

  /** The project's tasks, read; {@code then} runs the tests once they are known. */
  record Found(Path root, Result<List<Task>> tasks, boolean thenTests) implements Msg {}

  /** Run {@code task}. */
  record Pick(Task task, boolean background) implements Msg {}

  /** Run the first task the bar shows. */
  record First() implements Msg {}

  /** Run the project's tests. */
  record RunTests() implements Msg {}

  /** Run the last task again. */
  record RerunLast() implements Msg {}

  /**
   * Reads the build files at {@code root}: the text of those there, an empty text for the scripts.
   */
  static Map<String, String> read(Path root) throws IOException {
    var out = new HashMap<String, String>();
    for (var name : FILES) {
      var p = root.resolve(name);
      if (Files.isRegularFile(p)) {
        boolean text =
            name.equals("package.json")
                || name.endsWith(".toml")
                || name.toLowerCase(Locale.ROOT).contains("makefile")
                || name.equals("go.mod");
        out.put(name, text && Files.size(p) < 1_000_000 ? Files.readString(p) : "");
      }
    }
    return out;
  }

  private static Cmd<Pad.Msg> look(Path root, boolean thenTests) {
    return Cmd.perform(() -> find(read(root)), r -> new Found(root, r, thenTests));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var s = m.terminals();
    return switch (msg) {
      case Show() -> {
        var shown =
            m.panel(Pad.Panel.TASKS)
                .texts(m.find(), m.replace(), "", m.saveAs())
                .harness(m.harness().view(Harness.View.EDITOR));
        yield Next.of(shown, look(m.root(), false));
      }
      case Found(var root, var _, var _) when !root.equals(m.root()) -> Next.of(m);
      case Found(var _, var tasks, var thenTests) -> {
        var list = tasks.fold(t -> t, e -> List.<Task>of());
        var next = m.terminals(s.tasks(list));
        if (!thenTests) {
          yield Next.of(next);
        }
        var test = tests(list);
        yield test.isPresent()
            ? run(next, test.get(), false, env)
            : Toasts.show(
                next,
                Kit.Tone.INFO,
                "No tests found",
                "Lotuspad looks for tests in package.json, pom.xml, Gradle, a makefile, Cargo.toml,"
                    + " go.mod and pyproject.toml at the top of the folder.");
      }
      case Pick(var task, var background) -> run(m.panel(Pad.Panel.NONE), task, background, env);
      case First() -> {
        var hits = matching(s.tasks(), m.query());
        yield hits.isEmpty()
            ? Next.of(m)
            : run(m.panel(Pad.Panel.NONE), hits.getFirst(), false, env);
      }
      case RunTests() -> Next.of(m, look(m.root(), true));
      case RerunLast() ->
          s.last().map(t -> run(m, t, false, env)).orElseGet(() -> update(m, new Show(), env));
    };
  }

  /** Runs {@code task} in a new terminal tab, and keeps it as the last. */
  private static Next<Pad.Model, Pad.Msg> run(
      Pad.Model m, Task task, boolean background, Pad.Env env) {
    var kept = m.terminals(m.terminals().last(Optional.of(task)));
    return Terminals.update(
        kept,
        new Terminals.Run(
            task.name(),
            m.root(),
            command(task.line(), System.getenv(), Platform.current()),
            background),
        env);
  }

  // ---- view
  // -----------------------------------------------------------------------------------------

  /** The bar: a field that filters the tasks, and the tasks; Enter runs the first. */
  static Node<Pad.Msg> bar(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var hits = matching(m.terminals().tasks(), m.query());
    var shown = hits.subList(0, Math.min(hits.size(), 12));
    var list =
        ui.column(
                ui.each(
                    shown,
                    Task::name,
                    task ->
                        ui.row(
                                k.sidebarItem(
                                        k.text(task.name(), Type.SM).fontWeight(FontWeight.MEDIUM),
                                        task.line(),
                                        task.source(),
                                        false,
                                        new Pick(task, false))
                                    .grow(1),
                                k.button(
                                    "Run Task in Background",
                                    new Pick(task, true),
                                    Kit.Variant.GHOST,
                                    Kit.Size.SM))
                            .align(Align.CENTER)
                            .gap(t.space(1))))
            .gap(t.space(0.25f));
    return ui.column(
            ui.row(
                    k.input(m.query(), "Run task…", Pad.Query::new, true, Kit.Size.SM).grow(1),
                    k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                .gap(t.space(2))
                .align(Align.CENTER),
            hits.isEmpty()
                ? k.muted(
                    m.terminals().tasks().isEmpty()
                        ? "No tasks found in this folder"
                        : "No task matches")
                : list)
        .gap(t.space(2))
        .onKey("enter", new First());
  }
}
