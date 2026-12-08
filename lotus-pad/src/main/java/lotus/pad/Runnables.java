package lotus.pad;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lotus.api.Cmd;
import lotus.api.GutterButton;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.syntax.Languages;
import lotus.pad.text.Memo;

/**
 * What a file can run: its program's entry point and its tests, found in its text ({@link #find}),
 * each a run button in the editor's gutter on its line. A press works out the command from the
 * build files around the file ({@link #project}, read in a command, then the pure {@link #plan})
 * and runs it in a new terminal tab, kept as the last task so Rerun Last Task runs it again.
 *
 * <p>Found: Java's {@code main} (static or an instance {@code main} as Java 25 allows) and JUnit
 * and jqwik tests ({@code @Test}, {@code @Example}, {@code @Property}, ...), with their class as a
 * suite; Kotlin's {@code main} and {@code @Test}s; Python's {@code __main__} guard, {@code test_}
 * functions and {@code Test} classes; Go's {@code main} and {@code TestX}; Rust's {@code main} and
 * {@code #[test]}s; JavaScript's and TypeScript's {@code test}, {@code it} and {@code describe}.
 * Run with Maven, Gradle or Java's source launcher; pytest; {@code go}; Cargo; Vitest, Jest or
 * Node's test runner.
 *
 * <p>Finding and planning are pure. Laws ({@code RunnablesLawsTest}): every runnable's line holds
 * its name; a Java class's tests are exactly its annotated methods, each once, in order, with the
 * class as a suite when it has any; a plan's command quotes what it names.
 */
final class Runnables {

  private Runnables() {}

  /** What a runnable is. */
  enum Kind {
    /** A program's entry point. */
    MAIN,
    /** One test. */
    TEST,
    /** A class or block of tests, run together. */
    SUITE
  }

  /**
   * A thing to run.
   *
   * @param line its line, from 0
   * @param kind what it is
   * @param name its name: the test's or the class's; {@code main} for an entry point
   * @param owner the class or block it is in (Python's class, Java's top-level class), or empty
   * @param pkg its package or module (Java, Kotlin), or empty
   */
  record Runnable(int line, Kind kind, String name, String owner, String pkg) {
    Runnable {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(owner, "owner");
      Objects.requireNonNull(pkg, "pkg");
    }
  }

  /** The build that drives a file's project. */
  enum Build {
    MAVEN,
    GRADLE,
    CARGO,
    GO,
    NODE,
    NONE
  }

  /**
   * What is around a file: its build, the build's top folder, the nearest folder of a module of it,
   * whether the top has a wrapper script ({@code mvnw}, {@code gradlew}), and the nearest {@code
   * package.json}'s text.
   */
  record Project(
      Path root, Build build, Path top, Path module, boolean wrapper, String packageJson) {
    Project {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(build, "build");
      Objects.requireNonNull(top, "top");
      Objects.requireNonNull(module, "module");
      Objects.requireNonNull(packageJson, "packageJson");
    }
  }

  /** A command to run: the tab's title, the folder it runs in and the shell line. */
  record Plan(String title, Path folder, String line, boolean test) {
    Plan {
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(folder, "folder");
      Objects.requireNonNull(line, "line");
    }
  }

  // ---- finding
  // ------------------------------------------------------------------------------------

  private static final Pattern JAVA_PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;?");
  private static final Pattern JAVA_TYPE =
      Pattern.compile(
          "^\\s*(?:@\\w+(?:\\([^)]*\\))?\\s+)*(?:(?:public|protected"
              + "|private|abstract|final|static|sealed|non-sealed|strictfp|open|data|internal)\\s+)*"
              + "(?:class|record|enum|interface|object)\\s+(\\w+)");
  private static final Pattern JAVA_MAIN =
      Pattern.compile(
          "^\\s*(?:public\\s+|protected\\s+)?(?:static\\s+)?"
              + "(?:final\\s+)?void\\s+main\\s*\\(\\s*(?:(?:final\\s+)?String\\s*(?:\\[\\s*]|\\.\\.\\.)\\s*\\w+)?\\s*\\)");
  private static final Pattern JAVA_TEST =
      Pattern.compile(
          "^\\s*@(?:org\\.junit\\.(?:jupiter\\.api\\.)?)?(Test"
              + "|Example|Property|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\\b");
  private static final Pattern JAVA_METHOD =
      Pattern.compile(
          "^\\s*(?:(?:public|protected|private|static|final"
              + "|synchronized|abstract|default)\\s+)*(?:<[^>]*>\\s*)?[\\w.<>\\[\\],?\\s]+?\\s+(\\w+)\\s*\\(");
  private static final Pattern KOTLIN_MAIN =
      Pattern.compile("^\\s*(?:public\\s+)?fun\\s+main\\s*\\(");
  private static final Pattern KOTLIN_TEST =
      Pattern.compile("^\\s*@(Test|ParameterizedTest|RepeatedTest)\\b");
  private static final Pattern KOTLIN_FUN =
      Pattern.compile(
          "^\\s*(?:(?:public|internal|open|override|suspend)\\s+)*"
              + "fun\\s+(`[^`]+`|\\w+)\\s*\\(");
  private static final Pattern PY_MAIN =
      Pattern.compile("^if\\s+__name__\\s*==\\s*['\"]__main__['\"]\\s*:");
  private static final Pattern PY_CLASS = Pattern.compile("^class\\s+(\\w+)");
  private static final Pattern PY_TEST =
      Pattern.compile("^(\\s*)(?:async\\s+)?def\\s+(test\\w*)\\s*\\(");
  private static final Pattern GO_PACKAGE = Pattern.compile("^package\\s+(\\w+)");
  private static final Pattern GO_MAIN = Pattern.compile("^func\\s+main\\s*\\(\\s*\\)");
  private static final Pattern GO_TEST =
      Pattern.compile("^func\\s+(Test\\w*)\\s*\\(\\s*\\w+\\s+\\*testing\\.T\\s*\\)");
  private static final Pattern RUST_MAIN =
      Pattern.compile("^\\s*(?:pub\\s+)?(?:async\\s+)?fn\\s+main\\s*\\(");
  private static final Pattern RUST_TEST = Pattern.compile("^\\s*#\\[(?:\\w+::)?test\\b");
  private static final Pattern RUST_FN =
      Pattern.compile("^\\s*(?:pub(?:\\([^)]*\\))?\\s+)?(?:async\\s+)?fn\\s+(\\w+)");
  private static final Pattern JS_TEST =
      Pattern.compile(
          "^\\s*(test|it|describe)(?:\\.(?:only|concurrent))?\\s*\\(\\s*"
              + "(['\"`])((?:(?!\\2).)+)\\2");

  private record Key(CharSequence text, String language) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Key k && k.text == text && k.language.equals(language);
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(text) * 31 + language.hashCode();
    }
  }

  /**
   * Big enough to keep a 2 MB file's answer (a memo keeps nothing heavier than a tenth of its
   * weight), so scrolling it reads it once; the texts are the documents', so only versions left
   * behind by edits are held for it.
   */
  private static final Memo<Key, List<Runnable>> MEMO =
      new Memo<>(8, 64_000_000, k -> k.text().length());

  /** {@link #find}, kept for the text's identity, so a view drawn every frame reads a text once. */
  static List<Runnable> cached(String language, CharSequence text) {
    return MEMO.get(new Key(text, language), k -> find(k.language(), k.text()));
  }

  /**
   * What a file in {@code language} (as {@link Languages} names it) whose text is {@code text} can
   * run, by line.
   */
  static List<Runnable> find(String language, CharSequence text) {
    var lines = text.toString().split("\n", -1);
    return switch (language) {
      case "Java" -> jvm(lines, false);
      case "Kotlin" -> jvm(lines, true);
      case "Python" -> python(lines);
      case "Go" -> go(lines);
      case "Rust" -> rust(lines);
      case "JavaScript", "TypeScript" -> js(lines);
      default -> List.of();
    };
  }

  /**
   * A JVM file: types by brace depth, {@code main}, annotated tests, and each type with tests as a
   * suite.
   */
  private static List<Runnable> jvm(String[] lines, boolean kotlin) {
    var out = new ArrayList<Runnable>();
    var pkg = "";
    var types = new ArrayList<String[]>(); // name, depth inside it, line
    var top = "";
    int depth = 0;
    boolean testNext = false;
    boolean comment = false;
    var suites = new LinkedHashMap<String, Integer>();
    for (int i = 0; i < lines.length; i++) {
      var raw = lines[i];
      var code = code(raw, comment);
      comment = code.comment();
      var line = code.text();
      while (!types.isEmpty() && depth < Integer.parseInt(types.getLast()[1])) {
        types.removeLast();
      }
      Matcher m;
      if (line.contains("package") && (m = JAVA_PACKAGE.matcher(line)).find() && depth == 0) {
        pkg = m.group(1);
      } else if (declaresType(line) && (m = JAVA_TYPE.matcher(line)).find()) {
        var name = m.group(1);
        types.add(new String[] {name, String.valueOf(depth + 1), String.valueOf(i)});
        if (depth == 0) {
          top = name;
        }
      } else if (line.indexOf('@') >= 0
          && (kotlin ? KOTLIN_TEST : JAVA_TEST).matcher(line).find()) {
        testNext = true;
      } else if (testNext && !line.isBlank() && !line.strip().startsWith("@")) {
        var method = (kotlin ? KOTLIN_FUN : JAVA_METHOD).matcher(line);
        if (method.find()) {
          var name = method.group(1).replace("`", "");
          out.add(new Runnable(i, Kind.TEST, name, top, pkg));
          if (!types.isEmpty()) {
            suites.putIfAbsent(types.getFirst()[0], Integer.parseInt(types.getFirst()[2]));
          }
        }
        testNext = false;
      } else if (line.contains("main") && (kotlin ? KOTLIN_MAIN : JAVA_MAIN).matcher(line).find()) {
        var owner = kotlin && types.isEmpty() ? "" : top;
        out.add(new Runnable(i, Kind.MAIN, "main", owner, pkg));
      }
      depth += braces(line);
    }
    for (var s : suites.entrySet()) {
      out.add(new Runnable(s.getValue(), Kind.SUITE, s.getKey(), s.getKey(), pkg));
    }
    return sorted(out);
  }

  private static List<Runnable> python(String[] lines) {
    var out = new ArrayList<Runnable>();
    var cls = "";
    for (int i = 0; i < lines.length; i++) {
      var line = lines[i];
      Matcher m;
      if (PY_MAIN.matcher(line).find()) {
        out.add(new Runnable(i, Kind.MAIN, "main", "", ""));
      } else if ((m = PY_CLASS.matcher(line)).find()) {
        cls = m.group(1);
        if (cls.startsWith("Test")) {
          out.add(new Runnable(i, Kind.SUITE, cls, cls, ""));
        }
      } else if ((m = PY_TEST.matcher(line)).find()) {
        boolean inside = !m.group(1).isEmpty() && cls.startsWith("Test");
        out.add(new Runnable(i, Kind.TEST, m.group(2), inside ? cls : "", ""));
      } else if (!line.isBlank()
          && !Character.isWhitespace(line.charAt(0))
          && !line.startsWith("#")
          && !line.startsWith("@")) {
        cls = "";
      }
    }
    return out;
  }

  private static List<Runnable> go(String[] lines) {
    var out = new ArrayList<Runnable>();
    var pkg = "";
    for (int i = 0; i < lines.length; i++) {
      Matcher m;
      if ((m = GO_PACKAGE.matcher(lines[i])).find()) {
        pkg = m.group(1);
      } else if (GO_MAIN.matcher(lines[i]).find() && pkg.equals("main")) {
        out.add(new Runnable(i, Kind.MAIN, "main", "", pkg));
      } else if ((m = GO_TEST.matcher(lines[i])).find()) {
        out.add(new Runnable(i, Kind.TEST, m.group(1), "", pkg));
      }
    }
    return out;
  }

  private static List<Runnable> rust(String[] lines) {
    var out = new ArrayList<Runnable>();
    boolean testNext = false;
    for (int i = 0; i < lines.length; i++) {
      var line = lines[i];
      Matcher m;
      if (RUST_TEST.matcher(line).find()) {
        testNext = true;
      } else if (testNext && (m = RUST_FN.matcher(line)).find()) {
        out.add(new Runnable(i, Kind.TEST, m.group(1), "", ""));
        testNext = false;
      } else if (RUST_MAIN.matcher(line).find()) {
        out.add(new Runnable(i, Kind.MAIN, "main", "", ""));
      }
    }
    return out;
  }

  private static List<Runnable> js(String[] lines) {
    var out = new ArrayList<Runnable>();
    for (int i = 0; i < lines.length; i++) {
      var m = JS_TEST.matcher(lines[i]);
      if (m.find()) {
        out.add(
            new Runnable(
                i, m.group(1).equals("describe") ? Kind.SUITE : Kind.TEST, m.group(3), "", ""));
      }
    }
    return out;
  }

  private static List<Runnable> sorted(List<Runnable> out) {
    out.sort(Comparator.comparingInt(Runnable::line));
    return List.copyOf(out);
  }

  /**
   * A line's code with its strings, character literals and comments blanked, and whether a block
   * comment goes on.
   */
  private record Code(String text, boolean comment) {}

  private static Code code(String line, boolean inComment) {
    if (!inComment && line.indexOf('/') < 0 && line.indexOf('"') < 0 && line.indexOf('\'') < 0) {
      return new Code(line, false);
    }
    var out = new StringBuilder(line.length());
    boolean comment = inComment;
    char quote = 0;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      char next = i + 1 < line.length() ? line.charAt(i + 1) : 0;
      if (comment) {
        if (c == '*' && next == '/') {
          comment = false;
          i++;
        }
        out.append(' ');
      } else if (quote != 0) {
        if (c == '\\') {
          i++;
          out.append(' ');
        } else if (c == quote) {
          quote = 0;
          out.append(c);
        } else {
          out.append(' ');
        }
      } else if (c == '/' && next == '/') {
        break;
      } else if (c == '/' && next == '*') {
        comment = true;
        i++;
        out.append(' ');
      } else {
        if (c == '"' || c == '\'') {
          quote = c;
        }
        out.append(c);
      }
    }
    return new Code(out.toString(), comment);
  }

  /**
   * Whether {@code line} holds a word {@link #JAVA_TYPE} needs, so most lines are passed over
   * without a match.
   */
  private static boolean declaresType(String line) {
    return line.contains("class")
        || line.contains("record")
        || line.contains("enum")
        || line.contains("interface")
        || line.contains("object");
  }

  private static int braces(String code) {
    int n = 0;
    for (int i = 0; i < code.length(); i++) {
      char c = code.charAt(i);
      n += c == '{' ? 1 : c == '}' ? -1 : 0;
    }
    return n;
  }

  // ---- planning
  // -----------------------------------------------------------------------------------

  /**
   * The build around {@code file}, looked for from its folder up to {@code root}. Reads the disk.
   */
  static Project project(Path root, Path file) throws IOException {
    Path mavenTop = null,
        mavenModule = null,
        gradleTop = null,
        gradleModule = null,
        cargo = null,
        go = null,
        node = null;
    for (var dir = file.getParent(); dir != null && dir.startsWith(root); dir = dir.getParent()) {
      if (Files.isRegularFile(dir.resolve("pom.xml"))) {
        mavenTop = dir;
        mavenModule = mavenModule == null ? dir : mavenModule;
      }
      boolean gradle =
          Files.isRegularFile(dir.resolve("build.gradle"))
              || Files.isRegularFile(dir.resolve("build.gradle.kts"));
      if (gradle
          || Files.isRegularFile(dir.resolve("settings.gradle"))
          || Files.isRegularFile(dir.resolve("settings.gradle.kts"))) {
        gradleTop = dir;
        gradleModule = gradleModule == null && gradle ? dir : gradleModule;
      }
      cargo = cargo == null && Files.isRegularFile(dir.resolve("Cargo.toml")) ? dir : cargo;
      go = go == null && Files.isRegularFile(dir.resolve("go.mod")) ? dir : go;
      node = node == null && Files.isRegularFile(dir.resolve("package.json")) ? dir : node;
    }
    if (mavenTop != null) {
      return new Project(
          root,
          Build.MAVEN,
          mavenTop,
          mavenModule,
          Files.isRegularFile(mavenTop.resolve("mvnw")),
          "");
    }
    if (gradleTop != null) {
      return new Project(
          root,
          Build.GRADLE,
          gradleTop,
          gradleModule == null ? gradleTop : gradleModule,
          Files.isRegularFile(gradleTop.resolve("gradlew")),
          "");
    }
    if (cargo != null) {
      return new Project(root, Build.CARGO, cargo, cargo, false, "");
    }
    if (go != null) {
      return new Project(root, Build.GO, go, go, false, "");
    }
    if (node != null) {
      return new Project(
          root, Build.NODE, node, node, false, Files.readString(node.resolve("package.json")));
    }
    var folder = file.getParent() == null ? root : file.getParent();
    return new Project(root, Build.NONE, folder, folder, false, "");
  }

  /**
   * How to run {@code r} of {@code file} (in {@code language}) in project {@code p}; empty when
   * Lotuspad cannot tell (a JVM test with no build, a JavaScript program). Pure.
   */
  static Optional<Plan> plan(String language, Path file, Runnable r, Project p) {
    boolean test = r.kind() != Kind.MAIN;
    var title = title(file, r);
    return switch (language) {
      case "Java", "Kotlin" ->
          jvmLine(language, file, r, p).map(l -> new Plan(title, p.top(), l, test));
      case "Python" -> {
        var rel = rel(p.root(), file);
        var target =
            r.kind() == Kind.MAIN
                ? "python3 " + Tasks.quote(rel)
                : "python3 -m pytest "
                    + Tasks.quote(
                        rel
                            + (r.owner().isEmpty() || r.kind() == Kind.SUITE
                                ? ""
                                : "::" + r.owner())
                            + "::"
                            + r.name());
        yield Optional.of(new Plan(title, p.root(), target, test));
      }
      case "Go" -> {
        if (p.build() != Build.GO) {
          yield r.kind() == Kind.MAIN
              ? Optional.of(
                  new Plan(
                      title,
                      file.getParent(),
                      "go run " + Tasks.quote(file.getFileName().toString()),
                      false))
              : Optional.empty();
        }
        var dir = rel(p.top(), file.getParent());
        var pkg = dir.isEmpty() ? "." : "./" + dir;
        yield Optional.of(
            new Plan(
                title,
                p.top(),
                r.kind() == Kind.MAIN
                    ? "go run " + Tasks.quote(pkg)
                    : "go test -run " + Tasks.quote("^" + r.name() + "$") + " " + Tasks.quote(pkg),
                test));
      }
      case "Rust" -> {
        if (p.build() != Build.CARGO) {
          yield Optional.empty();
        }
        var rel = rel(p.top(), file);
        var bin =
            rel.startsWith("src/bin/")
                ? " --bin " + Tasks.quote(file.getFileName().toString().replaceFirst("\\.rs$", ""))
                : "";
        yield Optional.of(
            new Plan(
                title,
                p.top(),
                r.kind() == Kind.MAIN ? "cargo run" + bin : "cargo test " + Tasks.quote(r.name()),
                test));
      }
      case "JavaScript", "TypeScript" -> {
        if (r.kind() == Kind.MAIN) {
          yield Optional.empty();
        }
        var folder = p.build() == Build.NODE ? p.top() : file.getParent();
        var rel = Tasks.quote(rel(folder, file));
        var name = Tasks.quote(r.name());
        var line =
            p.packageJson().contains("\"vitest\"")
                ? "npx vitest run " + rel + " -t " + name
                : p.packageJson().contains("\"jest\"")
                    ? "npx jest " + rel + " -t " + name
                    : "node --test --test-name-pattern=" + name + " " + rel;
        yield Optional.of(new Plan(title, folder, line, true));
      }
      default -> Optional.empty();
    };
  }

  /** The name a run of {@code r} in {@code file} goes by: its terminal tab's title. */
  static String title(Path file, Runnable r) {
    return r.kind() == Kind.MAIN ? "Run " + file.getFileName() : "Test " + r.name();
  }

  private static Optional<String> jvmLine(String language, Path file, Runnable r, Project p) {
    var simple =
        r.owner().isEmpty()
            ? file.getFileName().toString().replaceFirst("\\.\\w+$", "")
            : r.owner();
    if (language.equals("Kotlin") && r.kind() == Kind.MAIN && r.owner().isEmpty()) {
      var base = file.getFileName().toString().replaceFirst("\\.kts?$", "");
      simple = Character.toUpperCase(base.charAt(0)) + base.substring(1) + "Kt";
    }
    var full = r.pkg().isEmpty() ? simple : r.pkg() + "." + simple;
    return switch (p.build()) {
      case MAVEN -> {
        var mvn = p.wrapper() ? "./mvnw" : "mvn";
        var module = rel(p.top(), p.module());
        var pl = module.isEmpty() ? "" : " -pl " + Tasks.quote(module);
        yield Optional.of(
            switch (r.kind()) {
              case MAIN ->
                  mvn
                      + " -q"
                      + pl
                      + (pl.isEmpty() ? "" : " -am")
                      + " compile && "
                      + mvn
                      + " -q"
                      + pl
                      + " exec:java "
                      + Tasks.quote("-Dexec.mainClass=" + full);
              case TEST, SUITE ->
                  mvn
                      + " -q"
                      + pl
                      + (pl.isEmpty() ? "" : " -am")
                      + " test "
                      + Tasks.quote(
                          "-Dtest=" + simple + (r.kind() == Kind.TEST ? "#" + r.name() : ""))
                      + " -Dsurefire.failIfNoSpecifiedTests=false";
            });
      }
      case GRADLE -> {
        var gradle = p.wrapper() ? "./gradlew" : "gradle";
        var module = rel(p.top(), p.module());
        var prefix = module.isEmpty() ? "" : ":" + module.replace('/', ':') + ":";
        yield Optional.of(
            switch (r.kind()) {
              case MAIN -> gradle + " " + prefix + "run";
              case TEST, SUITE ->
                  gradle
                      + " "
                      + prefix
                      + "test --tests "
                      + Tasks.quote(full + (r.kind() == Kind.TEST ? "." + r.name() : ""));
            });
      }
      default ->
          r.kind() == Kind.MAIN && language.equals("Java")
              ? Optional.of("java " + Tasks.quote(rel(p.top(), file)))
              : Optional.empty();
    };
  }

  /** {@code path} from {@code from}, with forward slashes; empty for the same folder. */
  static String rel(Path from, Path path) {
    return from.relativize(path).toString().replace(File.separatorChar, '/');
  }

  // ---- messages
  // -----------------------------------------------------------------------------------

  /** Messages of the run buttons. */
  sealed interface Msg extends Pad.Msg permits Run, Planned {}

  /** Run {@code runnable} of {@code file}. */
  record Run(Path file, Runnable runnable) implements Msg {}

  /**
   * How to run {@code runnable} of {@code file}, worked out from its project; empty when it cannot
   * be told.
   */
  record Planned(Path file, Runnable runnable, Result<Optional<Plan>> plan) implements Msg {}

  /** Whether {@code msg} comes from work in the background. */
  static boolean background(Msg msg) {
    return msg instanceof Planned;
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Run(var file, var r) -> {
        var root = m.root();
        var language = Languages.of(file.getFileName().toString()).name();
        yield Next.of(
            m,
            Cmd.perform(
                () -> plan(language, file, r, project(root, file)),
                plan -> new Planned(file, r, plan)));
      }
      case Planned(var file, var r, var result) ->
          result.fold(
              plan ->
                  plan.map(
                          p -> {
                            var kept =
                                m.terminals(
                                    m.terminals()
                                        .last(
                                            Optional.of(
                                                new Tasks.Task(
                                                    p.title(),
                                                    rel(m.root(), file),
                                                    p.line(),
                                                    p.test()))));
                            return Terminals.update(
                                kept,
                                new Terminals.Run(
                                    p.title(),
                                    p.folder(),
                                    Tasks.command(p.line(), System.getenv(), Platform.current()),
                                    false),
                                env);
                          })
                      .orElseGet(() ->
                          Toasts.show(
                              m,
                              Kit.Tone.INFO,
                              "Lotuspad cannot tell how to run this",
                              r.kind() == Kind.MAIN
                                  ? "No build file or launcher was found for "
                                      + file.getFileName()
                                      + "."
                                  : "Tests need a build: Maven, Gradle, Cargo, go.mod, pytest or a"
                                      + " package.json.")),
              err -> Toasts.show(m, Kit.Tone.ERROR, "Could not run " + r.name(), err));
    };
  }

  // ---- the gutter
  // ---------------------------------------------------------------------------------

  /** The setting that shows the run buttons. */
  static final String SETTING = "gutter.runnables";

  /**
   * Document {@code d}'s run buttons, in {@code color}: none for a file not on disk or with the
   * setting off.
   */
  static List<GutterButton<Pad.Msg>> buttons(Pad.Model m, Pad.Doc d, Theme theme) {
    if (d.path().isEmpty() || !m.prefs().options().bool(SETTING)) {
      return List.of();
    }
    var file = d.path().get();
    var found = cached(Languages.of(d.name()).name(), d.text());
    if (found.isEmpty()) {
      return List.of();
    }
    var out = new ArrayList<GutterButton<Pad.Msg>>(found.size());
    int last = -1;
    for (var r : found) {
      if (r.line()
          != last) { // a suite and its first test never share a line, but a line holds one button
        var title = title(file, r);
        var running =
            m.terminals().tabs().stream()
                .filter(t -> !t.shell() && t.running() && t.title().equals(title))
                .findFirst();
        out.add(
            running
                .map(t ->
                    new GutterButton<Pad.Msg>(
                        r.line(),
                        Icons.SQUARE,
                        Optional.of(theme.destructive()),
                        new Terminals.Stop(t.id())))
                .orElseGet(() ->
                    new GutterButton<>(
                        r.line(), Icons.PLAY, Optional.of(theme.success()), new Run(file, r))));
        last = r.line();
      }
    }
    return out;
  }
}
