package lotus.pad;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lotus.api.Cmd;
import lotus.api.GutterButton;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.core.Lines;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.syntax.Languages;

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

  /** How many documents' scans are kept, and the characters of their texts between them. */
  static final int SCANNED = 32;

  static final long SCANNED_CHARS = 64_000_000;

  /**
   * The scans kept, by document, the least recently asked dropped past the bounds; a scan holds its
   * document's text, so only versions left behind by edits are held for it.
   */
  private static final LinkedHashMap<Object, Scan> SCANS = new LinkedHashMap<>(16, 0.75f, true);

  /**
   * {@link #find} of document {@code doc}'s text, found from the scan of its last text: a key reads
   * the lines around the edit, not the file, and a view drawn every frame reads a text once.
   */
  static List<Runnable> cached(Object doc, String language, CharSequence text) {
    Scan kept;
    synchronized (SCANS) {
      kept = SCANS.get(doc);
    }
    if (kept != null && kept.text() == text && kept.language().equals(language)) {
      return kept.found();
    }
    var made = kept == null ? Scan.of(language, text) : kept.edited(language, text);
    synchronized (SCANS) {
      SCANS.put(doc, made);
      long chars = 0;
      for (var scan : SCANS.values()) {
        chars += scan.text().length();
      }
      var it = SCANS.values().iterator();
      while ((SCANS.size() > SCANNED || chars > SCANNED_CHARS) && SCANS.size() > 1) {
        chars -= it.next().text().length();
        it.remove();
      }
    }
    return made.found();
  }

  /**
   * What a file in {@code language} (as {@link Languages} names it) whose text is {@code text} can
   * run, by line.
   */
  static List<Runnable> find(String language, CharSequence text) {
    return Scan.of(language, text).found();
  }

  /**
   * What one line holds: a runnable, or (in a JVM file) a type declared outside any other, which
   * the suite of the tests inside it stands on.
   */
  private sealed interface Hit permits Found, Outer {}

  /**
   * A runnable without its line; {@code inType} says a JVM test is inside a type, whose outermost
   * one is then its suite.
   */
  private record Found(Kind kind, String name, String owner, String pkg, boolean inType)
      implements Hit {}

  /** A JVM type declared outside any other. */
  private record Outer(String name) implements Hit {}

  /** A line's effect: the state after it, and what it holds, or {@code null}. */
  private record Step(Object state, Hit hit) {}

  /**
   * A language's finding, line by line: a state carried from each line to the next (a value, told
   * apart by {@code equals}), and what a line holds given the state before it.
   */
  private interface Scanner {
    Object start();

    Step step(Object state, String line);
  }

  /**
   * A JVM file's state before a line: its package, the types it is inside, the last top-level type,
   * the brace depth, whether an annotation asked for a test, whether a block comment goes on.
   */
  private record Jvm(
      String pkg, Types types, String top, int depth, boolean testNext, boolean comment) {}

  /** The types a line is inside, innermost first: each name and the depth inside it. */
  private record Types(String name, int inside, Types outer) {}

  private record Py(String cls) {}

  private record Go(String pkg) {}

  private record Rust(boolean testNext) {}

  private static final Object NO_STATE = new Object();

  private static Scanner scanner(String language) {
    return switch (language) {
      case "Java" -> scanner(new Jvm("", null, "", 0, false, false), (s, l) -> jvm(s, l, false));
      case "Kotlin" -> scanner(new Jvm("", null, "", 0, false, false), (s, l) -> jvm(s, l, true));
      case "Python" -> scanner(new Py(""), Runnables::python);
      case "Go" -> scanner(new Go(""), Runnables::go);
      case "Rust" -> scanner(new Rust(false), Runnables::rust);
      case "JavaScript", "TypeScript" -> scanner(NO_STATE, (s, l) -> new Step(s, js(l)));
      default -> null;
    };
  }

  @SuppressWarnings("unchecked")
  private static <S> Scanner scanner(S start, BiFunction<S, String, Step> step) {
    return new Scanner() {
      @Override
      public Object start() {
        return start;
      }

      @Override
      public Step step(Object state, String line) {
        return step.apply((S) state, line);
      }
    };
  }

  /**
   * How many lines apart a scan keeps its state: a rescan after an edit starts at most this many
   * lines above it, and stops at most this many below it once the state is the one it was.
   */
  static final int MARK = 32;

  /**
   * A file's finding, kept so the next version of its text is found from it: the state before every
   * {@link #MARK}th line or so ({@code marks} ascending, the first 0), the lines that hold
   * something and what, and the state after the last line.
   *
   * <p>Law ({@code RunnablesScanLawsTest}): {@code of(language, was).edited(language, now).found()}
   * equals {@code find(language, now)} for any two texts.
   */
  record Scan(
      String language,
      CharSequence text,
      int[] marks,
      Object[] states,
      int[] lines,
      Hit[] hits,
      Object end,
      List<Runnable> found) {

    /** The finding of every line of {@code text}. */
    static Scan of(String language, CharSequence text) {
      var scanner = scanner(language);
      if (scanner == null) {
        return new Scan(
            language, text, new int[0], new Object[0], new int[0], new Hit[0], NO_STATE, List.of());
      }
      var all = text.toString().split("\n", -1);
      var made = new Made(language, scanner, all.length / MARK + 1);
      made.scan(scanner.start(), 0, l -> all[l], all.length, null, 0, 0);
      return made.done(text);
    }

    /**
     * The finding of {@code now}: when it and this scan's text are versions of one rope, the lines
     * from the mark above the edit are found again until the state at one of this scan's marks is
     * the one it had there, and the rest is this scan's, moved by the lines the edit added; else
     * every line.
     */
    Scan edited(String language, CharSequence now) {
      if (now == text && language.equals(this.language)) {
        return this;
      }
      if (!language.equals(this.language)
          || marks.length == 0
          || !(text instanceof Rope was)
          || !(now instanceof Rope rope)) {
        return of(language, now);
      }
      var changed = Lines.changed(was, rope);
      int k = Arrays.binarySearch(marks, changed.first());
      k = k >= 0 ? k : -k - 2;
      int from = marks[k];
      var made = new Made(language, scanner(language), marks.length + 1);
      for (int i = 0; i < k; i++) {
        made.mark(marks[i], states[i]);
      }
      for (int i = 0; i < hits.length && lines[i] < from; i++) {
        made.hit(lines[i], hits[i]);
      }
      int after = Arrays.binarySearch(marks, changed.lastWas() + 1);
      var text = Lines.of(rope);
      made.scan(
          states[k],
          from,
          text::line,
          text.count(),
          this,
          after >= 0 ? after : -after - 1,
          changed.shift());
      return made.done(rope);
    }
  }

  /** How many lines scans have read. For tests. */
  static long stepped;

  /** A scan being made. */
  private static final class Made {
    private final String language;
    private final Scanner scanner;
    private int[] marks;
    private Object[] states;
    private int markCount;
    private int[] lines = new int[16];
    private Hit[] hits = new Hit[16];
    private int hitCount;
    private Object end;

    Made(String language, Scanner scanner, int marks) {
      this.language = language;
      this.scanner = scanner;
      this.marks = new int[Math.max(1, marks)];
      this.states = new Object[this.marks.length];
    }

    void mark(int line, Object state) {
      if (markCount == marks.length) {
        marks = Arrays.copyOf(marks, markCount * 2);
        states = Arrays.copyOf(states, markCount * 2);
      }
      marks[markCount] = line;
      states[markCount++] = state;
    }

    void hit(int line, Hit hit) {
      if (hitCount == lines.length) {
        lines = Arrays.copyOf(lines, hitCount * 2);
        hits = Arrays.copyOf(hits, hitCount * 2);
      }
      lines[hitCount] = line;
      hits[hitCount++] = hit;
    }

    /**
     * Steps lines {@code from} to {@code count} from {@code state}, marking one every {@link #MARK}
     * lines. At {@code old}'s marks from index {@code after} on, moved by {@code shift} lines, a
     * state equal to the one {@code old} had there ends it: {@code old}'s marks, hits and end from
     * there are taken, moved.
     */
    void scan(
        Object state,
        int from,
        IntFunction<String> line,
        int count,
        Scan old,
        int after,
        int shift) {
      int marked = Integer.MIN_VALUE / 2;
      for (int l = from; l < count; l++) {
        if (old != null && after < old.marks.length && old.marks[after] + shift == l) {
          if (old.states[after].equals(state)) {
            for (int i = after; i < old.marks.length; i++) {
              mark(old.marks[i] + shift, old.states[i]);
            }
            int h = Arrays.binarySearch(old.lines, old.marks[after]);
            for (int i = h >= 0 ? h : -h - 1; i < old.hits.length; i++) {
              hit(old.lines[i] + shift, old.hits[i]);
            }
            end = old.end;
            return;
          }
          after++;
        }
        if (l - marked >= MARK) {
          mark(l, state);
          marked = l;
        }
        stepped++;
        var step = scanner.step(state, line.apply(l));
        if (step.hit() != null) {
          hit(l, step.hit());
        }
        state = step.state();
      }
      end = state;
    }

    /** The scan of {@code text} as made. */
    Scan done(CharSequence text) {
      var at = Arrays.copyOf(lines, hitCount);
      var held = Arrays.copyOf(hits, hitCount);
      return new Scan(
          language,
          text,
          Arrays.copyOf(marks, markCount),
          Arrays.copyOf(states, markCount),
          at,
          held,
          end,
          runnables(at, held, end));
    }
  }

  /**
   * The runnables of a file's hits, by line; in a JVM file each outermost type with tests is also a
   * suite of them, in the package the file ends in ({@code end}).
   */
  private static List<Runnable> runnables(int[] lines, Hit[] hits, Object end) {
    var out = new ArrayList<Runnable>(hits.length);
    var suites = new LinkedHashMap<String, Integer>();
    var outer = "";
    int outerLine = 0;
    for (int i = 0; i < hits.length; i++) {
      switch (hits[i]) {
        case Outer(var name) -> {
          outer = name;
          outerLine = lines[i];
        }
        case Found(var kind, var name, var owner, var pkg, var inType) -> {
          out.add(new Runnable(lines[i], kind, name, owner, pkg));
          if (inType) {
            suites.putIfAbsent(outer, outerLine);
          }
        }
      }
    }
    if (!(end instanceof Jvm jvm)) {
      return List.copyOf(out);
    }
    for (var s : suites.entrySet()) {
      out.add(new Runnable(s.getValue(), Kind.SUITE, s.getKey(), s.getKey(), jvm.pkg()));
    }
    return sorted(out);
  }

  /**
   * A JVM line: types by brace depth, {@code main}, annotated tests, each test inside a type marked
   * so its outermost type is a suite.
   */
  private static Step jvm(Jvm s, String raw, boolean kotlin) {
    var code = code(raw, s.comment());
    var line = code.text();
    int depth = s.depth();
    var types = s.types();
    while (types != null && depth < types.inside()) {
      types = types.outer();
    }
    var pkg = s.pkg();
    var top = s.top();
    boolean testNext = s.testNext();
    Hit hit = null;
    Matcher m;
    if (line.contains("package") && (m = JAVA_PACKAGE.matcher(line)).find() && depth == 0) {
      pkg = m.group(1);
    } else if (declaresType(line) && (m = JAVA_TYPE.matcher(line)).find()) {
      var name = m.group(1);
      if (types == null) {
        hit = new Outer(name);
      }
      types = new Types(name, depth + 1, types);
      if (depth == 0) {
        top = name;
      }
    } else if (line.indexOf('@') >= 0 && (kotlin ? KOTLIN_TEST : JAVA_TEST).matcher(line).find()) {
      testNext = true;
    } else if (testNext && !line.isBlank() && !line.strip().startsWith("@")) {
      var method = (kotlin ? KOTLIN_FUN : JAVA_METHOD).matcher(line);
      if (method.find()) {
        hit = new Found(Kind.TEST, method.group(1).replace("`", ""), top, pkg, types != null);
      }
      testNext = false;
    } else if (line.contains("main") && (kotlin ? KOTLIN_MAIN : JAVA_MAIN).matcher(line).find()) {
      hit = new Found(Kind.MAIN, "main", kotlin && types == null ? "" : top, pkg, false);
    }
    return new Step(new Jvm(pkg, types, top, depth + braces(line), testNext, code.comment()), hit);
  }

  private static Step python(Py s, String line) {
    Matcher m;
    if (PY_MAIN.matcher(line).find()) {
      return new Step(s, new Found(Kind.MAIN, "main", "", "", false));
    }
    if ((m = PY_CLASS.matcher(line)).find()) {
      var cls = m.group(1);
      return new Step(
          new Py(cls), cls.startsWith("Test") ? new Found(Kind.SUITE, cls, cls, "", false) : null);
    }
    if ((m = PY_TEST.matcher(line)).find()) {
      boolean inside = !m.group(1).isEmpty() && s.cls().startsWith("Test");
      return new Step(s, new Found(Kind.TEST, m.group(2), inside ? s.cls() : "", "", false));
    }
    if (!line.isBlank()
        && !Character.isWhitespace(line.charAt(0))
        && !line.startsWith("#")
        && !line.startsWith("@")) {
      return new Step(new Py(""), null);
    }
    return new Step(s, null);
  }

  private static Step go(Go s, String line) {
    Matcher m;
    if ((m = GO_PACKAGE.matcher(line)).find()) {
      return new Step(new Go(m.group(1)), null);
    }
    if (GO_MAIN.matcher(line).find() && s.pkg().equals("main")) {
      return new Step(s, new Found(Kind.MAIN, "main", "", s.pkg(), false));
    }
    if ((m = GO_TEST.matcher(line)).find()) {
      return new Step(s, new Found(Kind.TEST, m.group(1), "", s.pkg(), false));
    }
    return new Step(s, null);
  }

  private static Step rust(Rust s, String line) {
    Matcher m;
    if (RUST_TEST.matcher(line).find()) {
      return new Step(new Rust(true), null);
    }
    if (s.testNext() && (m = RUST_FN.matcher(line)).find()) {
      return new Step(new Rust(false), new Found(Kind.TEST, m.group(1), "", "", false));
    }
    if (RUST_MAIN.matcher(line).find()) {
      return new Step(s, new Found(Kind.MAIN, "main", "", "", false));
    }
    return new Step(s, null);
  }

  private static Hit js(String line) {
    var m = JS_TEST.matcher(line);
    return m.find()
        ? new Found(
            m.group(1).equals("describe") ? Kind.SUITE : Kind.TEST, m.group(3), "", "", false)
        : null;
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
    var found = cached(d.id(), Languages.of(d.name()).name(), d.text());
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
