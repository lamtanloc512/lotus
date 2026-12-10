package lotus.studio.domain.tasks;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The tasks a project declares (package.json scripts, Maven phases, Gradle tasks, make targets,
 * Cargo, Go, Python), found from the text of the build files at its top, and the picker's rules.
 * Pure.
 *
 * <p>Laws ({@code TaskRulesTest}): {@link #find} gives the same tasks in the same order for the
 * same files; {@link #matching} the empty query is every task, and a longer query a subset of a
 * shorter one's; {@link #quote} leaves a plain word as it is and puts anything else in single
 * quotes a POSIX shell reads back as the same word.
 */
public final class TaskRules {

  private TaskRules() {}

  /** The files at a project's top that declare tasks or say how to run them. */
  public static final List<String> FILES =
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

  /** Whether the text of {@code name}, one of {@link #FILES}, is read (else only its presence). */
  public static boolean read(String name) {
    return name.equals("package.json") || name.toLowerCase(Locale.ROOT).contains("makefile");
  }

  /** {@code s} as one shell word: as it is when it is plain, else in single quotes. */
  public static String quote(String s) {
    if (!s.isEmpty() && s.matches("[A-Za-z0-9_./:=@%+,-]+")) {
      return s;
    }
    return "'" + s.replace("'", "'\\''") + "'";
  }

  /**
   * The tasks the files in {@code files} (name to text, for those at the project's top) declare, in
   * a stable order: package scripts, Maven, Gradle, make, Cargo, Go, Python.
   */
  public static List<Task> find(Map<String, String> files) {
    var out = new ArrayList<Task>();
    var pkg = files.get("package.json");
    if (pkg != null) {
      String tool =
          files.containsKey("pnpm-lock.yaml")
              ? "pnpm"
              : files.containsKey("yarn.lock")
                  ? "yarn"
                  : files.containsKey("bun.lockb") || files.containsKey("bun.lock") ? "bun" : "npm";
      for (var name : PackageScripts.names(pkg)) {
        out.add(
            new Task(
                tool + ": " + name,
                "package.json",
                tool + " run " + quote(name),
                name.equals("test") || name.startsWith("test:")));
      }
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
        break;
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
   * variables or recipe lines.
   */
  public static List<String> targets(String makefile) {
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
  public static Optional<Task> tests(List<Task> tasks) {
    for (var t : tasks) {
      if (t.test()) {
        return Optional.of(t);
      }
    }
    return Optional.empty();
  }

  /** The tasks whose name or line holds every word of {@code query}, ignoring case, in order. */
  public static List<Task> matching(List<Task> tasks, String query) {
    var words = query.toLowerCase(Locale.ROOT).trim().split("\\s+");
    var out = new ArrayList<Task>();
    for (var t : tasks) {
      var text = (t.name() + " " + t.line()).toLowerCase(Locale.ROOT);
      boolean all = true;
      for (var w : words) {
        all &= text.contains(w);
      }
      if (all) {
        out.add(t);
      }
    }
    return List.copyOf(out);
  }

  /** The tasks state with the picker open on an empty field, the tasks found before kept. */
  public static Tasks show(Tasks s) {
    return s.picker(Optional.of(TaskPicker.EMPTY));
  }

  /** The picker's field changed: the first match chosen. */
  public static Tasks typed(Tasks s, String text) {
    return s.picker(s.picker().map(p -> new TaskPicker(text, 0)));
  }

  /** The chosen row moved by {@code delta}, wrapping round the matches. */
  public static Tasks move(Tasks s, int delta) {
    return s.picker(
        s.picker()
            .map(p -> {
              int n = matching(s.found(), p.typed()).size();
              return n == 0 ? p : new TaskPicker(p.typed(), Math.floorMod(p.selected() + delta, n));
            }));
  }

  /** The task the picker's chosen row shows, if any. */
  public static Optional<Task> chosen(Tasks s) {
    return s.picker()
        .flatMap(p -> {
          var hits = matching(s.found(), p.typed());
          return hits.isEmpty()
              ? Optional.empty()
              : Optional.of(hits.get(Math.clamp(p.selected(), 0, hits.size() - 1)));
        });
  }
}
