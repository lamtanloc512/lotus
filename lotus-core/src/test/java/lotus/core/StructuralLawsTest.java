package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Rope;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link Structural#grow}, Expand Selection with no language server. */
class StructuralLawsTest {

  /** A text and a range in it whose ends split no surrogate pair. */
  record Case(String text, TextRange range) {}

  private static final List<String> PIECES =
      List.of(
          "foo",
          "bar_1",
          " ",
          "  ",
          "\n",
          "\n    ",
          "\t",
          "(",
          ")",
          "[",
          "]",
          "{",
          "}",
          "\"",
          "'",
          "`",
          "\\",
          ",",
          ".",
          "😀",
          "é",
          "x😀y",
          "if (a) {\n  b();\n}\n");

  @Provide
  Arbitrary<Case> cases() {
    var text = Arbitraries.of(PIECES).list().ofMaxSize(40).map(p -> String.join("", p));
    return text.flatMap(t -> {
      var stops = new ArrayList<Integer>();
      for (int i = 0; i <= t.length(); i++) {
        if (i == 0 || i == t.length() || !Character.isLowSurrogate(t.charAt(i))) {
          stops.add(i);
        }
      }
      var at = Arbitraries.of(stops);
      return Combinators.combine(at, at)
          .as((a, b) -> new Case(t, new TextRange(Math.min(a, b), Math.max(a, b))));
    });
  }

  private static boolean splits(String text, int i) {
    return i > 0
        && i < text.length()
        && Character.isHighSurrogate(text.charAt(i - 1))
        && Character.isLowSurrogate(text.charAt(i));
  }

  @Property(tries = 2000)
  void growHoldsTheRangeStaysInTheTextAndIsLargerUnlessItIsTheWholeText(@ForAll("cases") Case c) {
    var grown = Structural.grow(Rope.of(c.text()), c.range());
    assertThat(grown.start()).isBetween(0, c.range().start());
    assertThat(grown.end()).isBetween(c.range().end(), c.text().length());
    boolean whole = c.range().start() == 0 && c.range().end() == c.text().length();
    if (whole) {
      assertThat(grown).isEqualTo(c.range());
    } else {
      assertThat(grown.length()).isGreaterThan(c.range().length());
    }
  }

  @Property(tries = 2000)
  void growNeverSplitsASurrogatePair(@ForAll("cases") Case c) {
    var grown = Structural.grow(Rope.of(c.text()), c.range());
    assertThat(splits(c.text(), grown.start())).isFalse();
    assertThat(splits(c.text(), grown.end())).isFalse();
  }

  private static List<String> chain(String text, int at) {
    var rope = Rope.of(text);
    var out = new ArrayList<String>();
    var r = new TextRange(at, at);
    while (true) {
      var next = Structural.grow(rope, r);
      if (next.equals(r)) {
        return out;
      }
      out.add(text.substring(next.start(), next.end()));
      r = next;
    }
  }

  @Example
  void aCaretGrowsThroughTheWordTheStringTheBracketsTheLineTheBlockAndTheText() {
    var text = "class A {\n  void f() {\n    call(x, \"one two\");\n  }\n}\n";
    assertThat(chain(text, text.indexOf("two") + 1))
        .containsExactly(
            "two",
            "one two",
            "\"one two\"",
            "x, \"one two\"",
            "(x, \"one two\")",
            "call(x, \"one two\");",
            "\n    call(x, \"one two\");\n  ",
            "{\n    call(x, \"one two\");\n  }",
            "void f() {\n    call(x, \"one two\");\n  }",
            "\n  void f() {\n    call(x, \"one two\");\n  }\n",
            "{\n  void f() {\n    call(x, \"one two\");\n  }\n}",
            "class A {\n  void f() {\n    call(x, \"one two\");\n  }\n}",
            text);
  }

  @Example
  void aWordOfSurrogatesIsWholeAndPythonBlocksGrowByIndent() {
    var text = "def f():\n    if x:\n        y = 1\n        z = 2\n    return 3\n";
    assertThat(chain(text, text.indexOf("y =")))
        .startsWith(
            "y",
            "y = 1",
            "y = 1\n        z = 2",
            "if x:\n        y = 1\n        z = 2",
            "if x:\n        y = 1\n        z = 2\n    return 3");
    assertThat(chain("a \uD835\uDC65\uD835\uDC66b c", 4))
        .first()
        .isEqualTo("\uD835\uDC65\uD835\uDC66b");
  }
}
