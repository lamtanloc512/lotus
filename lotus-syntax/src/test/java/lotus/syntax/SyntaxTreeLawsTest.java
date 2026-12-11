package lotus.syntax;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AddLifecycleHook;

/**
 * Laws of {@link SyntaxTree} on the real Java grammar: a tree reached by incremental reparses after
 * random edits, once settled, is the tree read from scratch, and so are its colours in every
 * window; the ranges around a place grow out to the whole text. Skipped without the native
 * libraries ({@link Natived}).
 */
@AddLifecycleHook(Natived.class)
class SyntaxTreeLawsTest {

  /** Pieces of Java, whole and broken: what typing passes through. */
  private static final List<String> PIECES =
      List.of(
          "class A {\n",
          "}\n",
          "  void run(int x) {\n    return;\n  }\n",
          "  static final int MAX_SIZE = 0x1F;\n",
          "  /* block\n comment */\n",
          "// line comment\n",
          "  String s = \"a \\\"quoted\\\" \\n\";\n",
          "  @Override public String toString() { return Map.of(); }\n",
          "  List<Map<String, Integer>> m = new ArrayList<>();\n",
          "  String t = \"\"\"\n    text block\n    \"\"\";\n",
          "record P(int x, int y) {}\n",
          "/*",
          "*/",
          "\"",
          "{",
          "}",
          "(",
          "\n",
          " ",
          "x",
          "FOO_BAR",
          "if (a < b) { b++; } else { a--; }\n");

  record Edit(double at, int removed, String inserted) {}

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.of(PIECES).list().ofMaxSize(12).map(l -> String.join("", l));
  }

  @Provide
  Arbitrary<List<Edit>> edits() {
    return Combinators.combine(
            Arbitraries.doubles().between(0, 1),
            Arbitraries.integers().between(0, 12),
            Arbitraries.of(PIECES).injectNull(0.3))
        .as((at, removed, inserted) -> new Edit(at, removed, inserted == null ? "" : inserted))
        .list()
        .ofMinSize(1)
        .ofMaxSize(10);
  }

  private static Rope apply(Rope text, Edit e) {
    int at = (int) Math.floor(e.at() * text.length());
    int to = Math.min(text.length(), at + e.removed());
    return text.replace(at, to, Rope.of(e.inserted()));
  }

  @Property(tries = 200)
  void anIncrementalReparseSettledIsTheTreeReadFromScratch(
      @ForAll("texts") String start, @ForAll("edits") List<Edit> edits) {
    var reader = Natived.java();
    var text = Rope.of(start);
    var tree = reader.read(text);
    for (var e : edits) {
      text = apply(text, e);
      tree = tree.next(text);
      var fresh = reader.read(text);
      assertThat(tree.settled().shape()).as("text %s", text).isEqualTo(fresh.shape());
    }
  }

  @Property(tries = 200)
  void aWindowIsColouredTheSameWithAndWithoutIncrementalReparsing(
      @ForAll("texts") String start,
      @ForAll("edits") List<Edit> edits,
      @ForAll double from,
      @ForAll double size) {
    var reader = Natived.java();
    var text = Rope.of(start);
    var tree = reader.read(text);
    for (var e : edits) {
      text = apply(text, e);
      tree = tree.next(text);
    }
    tree = tree.settled();
    int lines = text.lineCount();
    int first = (int) Math.floor(Math.abs(from) % 1 * lines);
    int last = Math.min(lines - 1, first + (int) Math.floor(Math.abs(size) % 1 * 40));
    assertThat(tree.spans(first, last)).isEqualTo(reader.read(text).spans(first, last));
  }

  @Property(tries = 200)
  void aLineIsColouredTheSameInEveryWindowThatHoldsIt(
      @ForAll("texts") String start, @ForAll double where, @ForAll double reach) {
    var text = Rope.of(start);
    var tree = Natived.java().read(text);
    int lines = text.lineCount();
    int line = (int) Math.floor(Math.abs(where) % 1 * lines);
    int up = (int) Math.floor(Math.abs(reach) % 1 * (line + 1));
    int last = Math.min(lines - 1, line + up);
    var window = tree.spans(line - up, last);
    assertThat(window.get(up)).isEqualTo(tree.spans(line, line).getFirst());
    for (var spans : window) {
      for (int i = 0; i < spans.size(); i++) {
        if (i > 0) {
          assertThat(spans.get(i).start()).isGreaterThanOrEqualTo(spans.get(i - 1).end());
        }
      }
    }
  }

  @Property(tries = 200)
  void theRangesAroundAPlaceGrowOutToTheWholeText(
      @ForAll("texts") String start, @ForAll double where) {
    var text = Rope.of(start);
    var tree = Natived.java().read(text);
    int at = (int) Math.floor(Math.abs(where) % 1 * (text.length() + 1));
    var around = tree.around(at);
    assertThat(around).isNotEmpty();
    for (int i = 0; i < around.size(); i++) {
      var r = around.get(i);
      assertThat(r.start()).isLessThanOrEqualTo(at);
      assertThat(r.end()).isGreaterThanOrEqualTo(Math.min(at, text.length()));
      if (i > 0) {
        var inner = around.get(i - 1);
        assertThat(r.start()).isLessThanOrEqualTo(inner.start());
        assertThat(r.end()).isGreaterThanOrEqualTo(inner.end());
        assertThat(r.length()).isGreaterThan(inner.length());
      }
    }
    assertThat(around.getLast().start()).isZero();
    assertThat(around.getLast().end()).isEqualTo(text.length());
  }

  @Property(tries = 200)
  void foldsLieInsideTheTextAndFoldAtLeastOneLine(@ForAll("texts") String start) {
    var text = Rope.of(start);
    var folds = Natived.java().read(text).folds();
    for (var r : folds.all()) {
      assertThat(r.last()).isGreaterThan(r.header());
      assertThat(r.last()).isLessThan(text.lineCount());
    }
  }
}
