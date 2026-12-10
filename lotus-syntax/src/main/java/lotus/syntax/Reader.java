package lotus.syntax;

import io.github.treesitter.jtreesitter.InputEdit;
import io.github.treesitter.jtreesitter.InputEncoding;
import io.github.treesitter.jtreesitter.Language;
import io.github.treesitter.jtreesitter.Parser;
import io.github.treesitter.jtreesitter.Point;
import io.github.treesitter.jtreesitter.Query;
import io.github.treesitter.jtreesitter.QueryCapture;
import io.github.treesitter.jtreesitter.QueryCursor;
import io.github.treesitter.jtreesitter.QueryMatch;
import io.github.treesitter.jtreesitter.Tree;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Rope;

/**
 * One grammar loaded: its language, its highlight query and its fold query, compiled once. Engine
 * (OOP) for the life of the process; thread-safe, since a parse takes a parser of its own and a
 * query a cursor of its own.
 *
 * <p>The text goes to the parser in chunks read from the {@link Rope} ({@link #CHUNK} characters at
 * most, in UTF-16), so a parse after an edit reads the text near the edit, not the whole of it. A
 * parse takes a new parser and closes it: jtreesitter 0.27 keeps every chunk a parser was handed
 * until the parser closes.
 */
public final class Reader {

  /** How many characters the parser is handed at a time. */
  static final int CHUNK = 4096;

  private final Grammar grammar;
  private final Language language;
  private final Query highlights;
  private final TextChecks checks;
  private final Query folds;

  private Reader(
      Grammar grammar, Language language, Query highlights, TextChecks checks, Query folds) {
    this.grammar = grammar;
    this.language = language;
    this.highlights = highlights;
    this.checks = checks;
    this.folds = folds;
  }

  static Reader of(Grammar g, Language language) {
    var source = g.highlights();
    TextChecks checks;
    try (var full = new Query(language, source)) {
      int n = full.getPatternCount();
      var starts = new int[n];
      var ends = new int[n];
      for (int i = 0; i < n; i++) {
        starts[i] = full.startByteForPattern(i);
        ends[i] = full.endByteForPattern(i);
      }
      checks = TextChecks.read(source, starts, ends);
    }
    var bare = new Query(language, checks.stripped());
    var foldQuery =
        new Query(
            language,
            "["
                + String.join(" ", g.folds().stream().sorted().map(t -> "(" + t + ")").toList())
                + "] @fold");
    return new Reader(g, language, bare, checks, foldQuery);
  }

  /** The grammar this reads. */
  public Grammar grammar() {
    return grammar;
  }

  /** {@code text} read whole. */
  public SyntaxTree read(Rope text) {
    return new SyntaxTree(this, text, parse(text, null));
  }

  /** {@code text} parsed; {@code old}, if given, already edited to match it. */
  Tree parse(Rope text, Tree old) {
    try (var parser = new Parser(language)) {
      return parser
          .parse(
              (offset, point) -> {
                int from = offset / 2;
                if (from >= text.length()) {
                  return null;
                }
                return text.subSequence(from, Math.min(text.length(), from + CHUNK)).toString();
              },
              InputEncoding.UTF_16LE,
              old,
              null)
          .orElseThrow();
    }
  }

  /** The edit that turns {@code before} into {@code after}, as Tree-sitter counts it. */
  static InputEdit edit(Rope before, Rope after) {
    int start = before.commonPrefix(after);
    int suffix =
        Math.min(before.commonSuffix(after), Math.min(before.length(), after.length()) - start);
    int oldEnd = before.length() - suffix;
    int newEnd = after.length() - suffix;
    return new InputEdit(
        2 * start,
        2 * oldEnd,
        2 * newEnd,
        point(before, start),
        point(before, oldEnd),
        point(after, newEnd));
  }

  private static Point point(Rope r, int offset) {
    int line = r.lineOf(offset);
    return new Point(line, 2 * (offset - r.lineStart(line)));
  }

  /**
   * The highlight captures of {@code tree} over characters {@code from..to} of {@code text}, those
   * whose pattern's predicates hold.
   */
  List<Painter.Capture> captures(Tree tree, Rope text, int from, int to) {
    var out = new ArrayList<Painter.Capture>();
    try (var cursor = new QueryCursor(highlights)) {
      cursor.setByteRange(2 * from, 2 * to);
      cursor
          .findCaptures(tree.getRootNode())
          .forEach(e -> {
            var match = e.getValue();
            var capture = match.captures().get(e.getKey());
            int pattern = match.patternIndex();
            if (checks.any(pattern) && !checks.holds(pattern, c -> texts(match, c, text))) {
              return;
            }
            var node = capture.node();
            out.add(
                new Painter.Capture(
                    node.getStartByte() / 2,
                    node.getEndByte() / 2,
                    pattern,
                    capture.name().startsWith("_") ? Painter.NONE : capture.name()));
          });
    }
    return out;
  }

  private static List<CharSequence> texts(QueryMatch match, String name, Rope text) {
    var out = new ArrayList<CharSequence>(1);
    for (QueryCapture c : match.captures()) {
      if (c.name().equals(name)) {
        out.add(text.subSequence(c.node().getStartByte() / 2, c.node().getEndByte() / 2));
      }
    }
    return out;
  }

  /** The nodes of {@code tree} that fold, as {start line, end line, end column} in characters. */
  List<int[]> foldNodes(Tree tree) {
    var out = new ArrayList<int[]>();
    try (var cursor = new QueryCursor(folds)) {
      cursor
          .findCaptures(tree.getRootNode())
          .forEach(e -> {
            var node = e.getValue().captures().get(e.getKey()).node();
            var s = node.getStartPoint();
            var t = node.getEndPoint();
            if (t.row() > s.row()) {
              out.add(new int[] {s.row(), t.row(), t.column() / 2});
            }
          });
    }
    return out;
  }
}
