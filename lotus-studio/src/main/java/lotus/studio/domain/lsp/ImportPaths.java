package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.TextRange;

/**
 * The path an import names, at a place of a source file: the whole of {@code github.com/x/y/util}
 * in a Go import, {@code react} in {@code import … from "react"} or {@code require("react")},
 * {@code os.path} in Python's {@code import os.path} or {@code from os.path import join}, {@code
 * java.util.List} in a Java, Kotlin, Scala or Groovy import, and the like in Rust ({@code use
 * std::collections::HashMap}), C and C++ ({@code #include <vector>}), C# ({@code using
 * System.Text;}), Swift, Haskell, PHP ({@code use App\Models\User;}), Ruby ({@code require
 * "json"}), Dart, Lua and Zig ({@code @import("std")}). Pure.
 *
 * <p>Laws ({@code ImportPathsLawsTest}): the range found holds the index asked about and lies on
 * its line; on an import, every index of the path gives the same range, whose text is the path; a
 * string or a name on a line that imports nothing is never a path; any text and index give an
 * answer.
 */
public final class ImportPaths {

  private ImportPaths() {}

  /** How far before a Go line the {@code import (} of its block is looked for. */
  static final int GO_BLOCK = 64 * 1024;

  private static final Pattern GO_SPEC =
      Pattern.compile("^\\s*(?:import\\s+)?(?:[\\p{L}_][\\p{L}\\p{N}_]*\\s+|\\.\\s+)?$");
  private static final Pattern GO_AFTER = Pattern.compile("^\\s*(?:;\\s*)?(?://.*|/\\*.*)?$");
  private static final Pattern JS_BEFORE =
      Pattern.compile("(?:\\bfrom|^\\s*import|\\bimport\\s*\\(|\\brequire\\s*\\()\\s*$");
  private static final String DOTTED =
      "[\\p{L}_][\\p{L}\\p{N}_]*(?:\\s*\\.\\s*[\\p{L}_][\\p{L}\\p{N}_]*)*";
  private static final Pattern PY_IMPORT =
      Pattern.compile(
          "^\\s*import\\s+("
              + DOTTED
              + "(?:\\s+as\\s+\\w+)?(?:\\s*,\\s*"
              + DOTTED
              + "(?:\\s+as\\s+\\w+)?)*)");
  private static final Pattern PY_FROM =
      Pattern.compile("^\\s*from\\s+(\\.*(?:" + DOTTED + ")?)\\s+import\\b");
  private static final Pattern JVM_IMPORT =
      Pattern.compile("^\\s*import\\s+(?:static\\s+)?(" + DOTTED + ")");
  private static final Pattern RUST_USE =
      Pattern.compile(
          "^\\s*(?:pub(?:\\([^)]*\\))?\\s+)?(?:use|extern\\s+crate)\\s+((?:::)?[\\p{L}_][\\p{L}\\p{N}_]*(?:::[\\p{L}_][\\p{L}\\p{N}_]*)*)");
  private static final Pattern CS_USING =
      Pattern.compile(
          "^\\s*(?:global\\s+)?using\\s+(?:static\\s+)?(?:\\w+\\s*=\\s*)?(" + DOTTED + ")\\s*;");
  private static final Pattern SWIFT_IMPORT =
      Pattern.compile(
          "^\\s*(?:@\\w+\\s+)*import\\s+(?:(?:typealias|struct|class|enum|protocol|let|var|func)\\s+)?("
              + DOTTED
              + ")");
  private static final Pattern HS_IMPORT =
      Pattern.compile("^\\s*import\\s+(?:qualified\\s+)?(" + DOTTED + ")");
  private static final Pattern PHP_USE =
      Pattern.compile(
          "^\\s*use\\s+(?:function\\s+|const\\s+)?(\\\\?[\\p{L}_][\\p{L}\\p{N}_]*(?:\\\\[\\p{L}_][\\p{L}\\p{N}_]*)*)");
  private static final Pattern C_INCLUDE =
      Pattern.compile("^\\s*#\\s*(?:include|import|include_next)\\s*([<\"])([^>\"]+)[>\"]");
  private static final Pattern PHP_BEFORE =
      Pattern.compile("\\b(?:require|require_once|include|include_once)\\s*\\(?\\s*$");
  private static final Pattern RUBY_BEFORE =
      Pattern.compile("^\\s*(?:require|require_relative|load)\\s*\\(?\\s*$");
  private static final Pattern DART_BEFORE = Pattern.compile("^\\s*(?:import|export|part)\\s+$");
  private static final Pattern LUA_BEFORE = Pattern.compile("\\brequire\\s*\\(?\\s*$");
  private static final Pattern ZIG_BEFORE = Pattern.compile("@(?:import|cImport|cInclude)\\(\\s*$");
  private static final Pattern NAME = Pattern.compile(DOTTED);
  private static final Pattern AS = Pattern.compile("\\s+as\\s+\\w+");

  /** The languages whose imports are read, by how they write them. */
  enum Syntax {
    GO,
    SCRIPT,
    PYTHON,
    JVM,
    RUST,
    C,
    CSHARP,
    SWIFT,
    HASKELL,
    PHP,
    RUBY,
    DART,
    LUA,
    ZIG,
    NONE
  }

  static Syntax syntax(String fileName) {
    var lower = fileName.toLowerCase(Locale.ROOT);
    int dot = lower.lastIndexOf('.');
    var ext = dot < 0 ? "" : lower.substring(dot + 1);
    return switch (ext) {
      case "go" -> Syntax.GO;
      case "ts", "tsx", "js", "jsx", "mjs", "cjs", "mts", "cts", "vue", "svelte" -> Syntax.SCRIPT;
      case "py", "pyi" -> Syntax.PYTHON;
      case "java", "kt", "kts", "scala", "sc", "groovy", "gradle" -> Syntax.JVM;
      case "rs" -> Syntax.RUST;
      case "c", "h", "cc", "cpp", "cxx", "hpp", "hh", "hxx", "m", "mm" -> Syntax.C;
      case "cs" -> Syntax.CSHARP;
      case "swift" -> Syntax.SWIFT;
      case "hs" -> Syntax.HASKELL;
      case "php" -> Syntax.PHP;
      case "rb" -> Syntax.RUBY;
      case "dart" -> Syntax.DART;
      case "lua" -> Syntax.LUA;
      case "zig" -> Syntax.ZIG;
      default -> Syntax.NONE;
    };
  }

  /**
   * The whole import path at character {@code index} of {@code text}, a file named {@code
   * fileName}: for Go and scripts the string's contents without its quotes, for Python and the JVM
   * the dotted name (without a Java import's {@code .*}). Empty off a path, on a line that is no
   * import, and in a language it does not read.
   */
  public static Optional<TextRange> at(String fileName, CharSequence text, int index) {
    if (index < 0 || index >= text.length() || text.charAt(index) == '\n') {
      return Optional.empty();
    }
    int start = index;
    while (start > 0 && text.charAt(start - 1) != '\n') {
      start--;
    }
    int end = index;
    while (end < text.length() && text.charAt(end) != '\n') {
      end++;
    }
    var line = text.subSequence(start, end).toString();
    int col = index - start;
    int from = start;
    var found =
        switch (syntax(fileName)) {
          case GO -> go(text, start, line, col);
          case SCRIPT -> script(line, col);
          case PYTHON -> python(line, col);
          case JVM -> named(JVM_IMPORT, line, col);
          case RUST -> named(RUST_USE, line, col);
          case C -> include(line, col);
          case CSHARP -> named(CS_USING, line, col);
          case SWIFT -> named(SWIFT_IMPORT, line, col);
          case HASKELL -> named(HS_IMPORT, line, col);
          case PHP -> named(PHP_USE, line, col).or(() -> quoted(line, col, PHP_BEFORE));
          case RUBY -> quoted(line, col, RUBY_BEFORE);
          case DART -> quoted(line, col, DART_BEFORE);
          case LUA -> quoted(line, col, LUA_BEFORE);
          case ZIG -> quoted(line, col, ZIG_BEFORE);
          case NONE -> Optional.<TextRange>empty();
        };
    return found.map(r -> new TextRange(from + r.start(), from + r.end()));
  }

  /** What a module path without one may end with, in the order a bundler tries them. */
  private static final List<String> MODULE_ENDINGS =
      List.of(".ts", ".tsx", ".d.ts", ".js", ".jsx", ".mjs", ".cjs");

  /**
   * The files a link to {@code target} may mean, in the order they are tried: the path itself, the
   * path with each ending a module path may leave out ({@code ./util} for {@code util.ts}), then
   * the folder's {@code index} file with each ending.
   */
  public static List<Path> files(Path target) {
    var out = new ArrayList<Path>();
    out.add(target);
    var name = target.getFileName();
    if (name == null) {
      return List.copyOf(out);
    }
    for (var ending : MODULE_ENDINGS) {
      out.add(target.resolveSibling(name + ending));
    }
    for (var ending : MODULE_ENDINGS) {
      out.add(target.resolve("index" + ending));
    }
    return List.copyOf(out);
  }

  /**
   * The one place to go of the {@code places} a server gave for the import path {@code path}: a
   * package answers with each of its files (gopls), so the file that documents it ({@code doc.go})
   * comes first, then the file named after the path's last segment, then the first place. Empty
   * only when there are none.
   */
  public static Optional<Lsp.Location> entry(List<Lsp.Location> places, String path) {
    if (places.size() <= 1) {
      return places.stream().findFirst();
    }
    var last = path.substring(path.lastIndexOf('/') + 1);
    Lsp.Location named = null;
    for (var p : places) {
      var name = p.file().getFileName() == null ? "" : p.file().getFileName().toString();
      int dot = name.lastIndexOf('.');
      var stem = dot < 0 ? name : name.substring(0, dot);
      if (stem.equals("doc")) {
        return Optional.of(p);
      }
      if (named == null && stem.equals(last)) {
        named = p;
      }
    }
    return Optional.of(named == null ? places.getFirst() : named);
  }

  /** The string literal of {@code line} that {@code col} is in, its contents' range. */
  private static Optional<TextRange> literal(String line, int col, String quotes) {
    int i = 0;
    while (i < line.length()) {
      char c = line.charAt(i);
      if (c == '/' && i + 1 < line.length() && line.charAt(i + 1) == '/') {
        return Optional.empty();
      }
      if (quotes.indexOf(c) < 0) {
        i++;
        continue;
      }
      int close = i + 1;
      while (close < line.length() && line.charAt(close) != c) {
        close += line.charAt(close) == '\\' && c != '`' ? 2 : 1;
      }
      if (close >= line.length()) {
        return Optional.empty();
      }
      if (col > i && col < close) {
        return close > i + 1 ? Optional.of(new TextRange(i + 1, close)) : Optional.empty();
      }
      i = close + 1;
    }
    return Optional.empty();
  }

  private static Optional<TextRange> go(CharSequence text, int lineStart, String line, int col) {
    var lit = literal(line, col, "\"`");
    if (lit.isEmpty()) {
      return Optional.empty();
    }
    var r = lit.get();
    var before = line.substring(0, r.start() - 1);
    if (!GO_SPEC.matcher(before).matches()
        || !GO_AFTER.matcher(line.substring(r.end() + 1)).matches()) {
      return Optional.empty();
    }
    if (before.strip().startsWith("import")) {
      return lit;
    }
    return inGoBlock(text, lineStart) ? lit : Optional.empty();
  }

  /** Whether the line starting at {@code lineStart} is inside an {@code import ( … )} block. */
  private static boolean inGoBlock(CharSequence text, int lineStart) {
    int end = lineStart - 1;
    int floor = Math.max(0, lineStart - GO_BLOCK);
    while (end > floor) {
      int start = end;
      while (start > 0 && text.charAt(start - 1) != '\n') {
        start--;
      }
      var line = text.subSequence(start, end).toString().strip();
      if (line.startsWith("import") && line.substring(6).strip().startsWith("(")) {
        return !line.contains(")");
      }
      if (line.startsWith(")") || line.startsWith("func ") || line.startsWith("package ")) {
        return false;
      }
      end = start - 1;
    }
    return false;
  }

  private static Optional<TextRange> script(String line, int col) {
    var lit = literal(line, col, "\"'");
    if (lit.isEmpty()) {
      return Optional.empty();
    }
    var before = line.substring(0, lit.get().start() - 1);
    return JS_BEFORE.matcher(before).find() ? lit : Optional.empty();
  }

  private static Optional<TextRange> python(String line, int col) {
    var from = PY_FROM.matcher(line);
    if (from.find()) {
      return within(from.start(1), from.end(1), col);
    }
    var imp = PY_IMPORT.matcher(line);
    if (!imp.find()) {
      return Optional.empty();
    }
    var names = NAME.matcher(line);
    names.region(imp.start(1), imp.end(1));
    int skipUntil = -1;
    while (names.find()) {
      if (names.start() < skipUntil) {
        continue;
      }
      var as = AS.matcher(line);
      as.region(names.end(), imp.end(1));
      boolean aliased = as.lookingAt();
      if (aliased) {
        skipUntil = as.end();
      }
      var r = within(names.start(), names.end(), col);
      if (r.isPresent()) {
        return r;
      }
    }
    return Optional.empty();
  }

  /** The name {@code p}'s first group matches on {@code line}, when {@code col} is in it. */
  private static Optional<TextRange> named(Pattern p, String line, int col) {
    var m = p.matcher(line);
    return m.find() ? within(m.start(1), m.end(1), col) : Optional.empty();
  }

  /** The string at {@code col} when what comes before it on the line matches {@code before}. */
  private static Optional<TextRange> quoted(String line, int col, Pattern before) {
    var lit = literal(line, col, "\"'");
    return lit.filter(r -> before.matcher(line.substring(0, r.start() - 1)).find());
  }

  private static Optional<TextRange> include(String line, int col) {
    var m = C_INCLUDE.matcher(line);
    return m.find() ? within(m.start(2), m.end(2), col) : Optional.empty();
  }

  private static Optional<TextRange> within(int from, int to, int col) {
    return from < to && col >= from && col < to
        ? Optional.of(new TextRange(from, to))
        : Optional.empty();
  }
}
