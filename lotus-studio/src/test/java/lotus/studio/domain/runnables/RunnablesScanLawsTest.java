package lotus.studio.domain.runnables;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A scan found from the scan of an earlier version of a text equals the scan of the text found from
 * its first line ({@link Runnables.Scan}).
 */
class RunnablesScanLawsTest {

  /** Lines that open and close types, blocks and comments, and hold runnables, in each language. */
  private static final List<String> LINES =
      List.of(
          "package a.b;",
          "package c;",
          "class A {",
          "public class B {",
          "}",
          "{",
          "@Test",
          "@Property",
          "void m() {",
          "  void t() {",
          "public static void main(String[] args) {",
          "fun main() {",
          "fun `a test`() {",
          "object O {",
          "/* open",
          "*/",
          "// note {",
          "  var s = \"}\";",
          "interface I {",
          "record R() {",
          "",
          "  x();",
          "if __name__ == '__main__':",
          "class TestFoo:",
          "    def test_a(self):",
          "def test_b():",
          "package main",
          "func main() {",
          "func TestX(t *testing.T) {",
          "#[test]",
          "fn it_works() {",
          "fn main() {",
          "test('a', () => {",
          "describe(\"b\", () => {");

  /** An edit: replace {@code length} characters at {@code at} (both a fraction) with lines. */
  record Edit(double at, double length, List<String> lines, boolean breakAfter) {
    Rope on(Rope text) {
      int from = (int) (at * text.length());
      int to = Math.min(text.length(), from + (int) (length * Math.min(200, text.length())));
      var with = String.join("\n", lines) + (breakAfter ? "\n" : "");
      return text.replace(from, to, Rope.of(with));
    }
  }

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.of(LINES).list().ofMaxSize(300).map(l -> String.join("\n", l));
  }

  @Provide
  Arbitrary<List<Edit>> edits() {
    return Combinators.combine(
            Arbitraries.doubles().between(0, 1),
            Arbitraries.doubles().between(0, 1),
            Arbitraries.of(LINES).list().ofMaxSize(4),
            Arbitraries.of(true, false))
        .as(Edit::new)
        .list()
        .ofMinSize(1)
        .ofMaxSize(6);
  }

  @Provide
  Arbitrary<String> languages() {
    return Arbitraries.of("Java", "Kotlin", "Python", "Go", "Rust", "JavaScript", "Markdown");
  }

  @Property(tries = 500)
  void aScanFoundFromAnEarlierVersionEqualsTheScanFromTheTop(
      @ForAll("texts") String text,
      @ForAll("edits") List<Edit> edits,
      @ForAll("languages") String language) {
    var rope = Rope.of(text);
    var scan = Runnables.Scan.of(language, rope);
    for (var edit : edits) {
      rope = edit.on(rope);
      scan = scan.edited(language, rope);
      assertThat(scan.found()).isEqualTo(Runnables.find(language, rope));
    }
  }

  @Property(tries = 200)
  void aKeyTypedReadsTheLinesAroundIt(
      @ForAll("texts") String text, @ForAll("languages") String language) {
    var rope = Rope.of(text + "\n" + "  x();\n".repeat(400) + text);
    var scan = Runnables.Scan.of(language, rope);
    var typed = rope.replace(rope.length() / 2, rope.length() / 2, Rope.of("y"));
    long before = Runnables.stepped;
    assertThat(scan.edited(language, typed).found()).isEqualTo(Runnables.find(language, typed));
    long read = Runnables.stepped - before - typed.lineCount();
    assertThat(read).as("lines read again for one key").isLessThanOrEqualTo(2 * Runnables.MARK);
  }

  @Example
  void anEditThatOpensABlockFindsTheRestAgain() {
    var text =
        "package p;\nclass A {\n"
            + "  void x() {\n  }\n".repeat(100)
            + "  @Test\n  void last() {\n  }\n}\nclass B {\n  @Test\n  void b() {\n  }\n}\n";
    var rope = Rope.of(text);
    var scan = Runnables.Scan.of("Java", rope);
    var opened =
        rope.replace(text.indexOf("class A {") + 9, text.indexOf("class A {") + 9, Rope.of(" {"));
    assertThat(scan.edited("Java", opened).found()).isEqualTo(Runnables.find("Java", opened));
    var renamed = rope.replace(0, "package p;".length(), Rope.of("package q;"));
    assertThat(scan.edited("Java", renamed).found())
        .isEqualTo(Runnables.find("Java", renamed))
        .allSatisfy(r -> assertThat(r.pkg()).isEqualTo("q"));
  }

  @Example
  void aDocumentsRunnablesFollowItsEdits() {
    var rope = Rope.of("package p;\nclass A {\n  @Test\n  void a() {\n  }\n}\n");
    var doc = new Object();
    assertThat(Runnables.cached(doc, "Java", rope)).hasSize(2);
    var more =
        rope.replace(rope.length() - 2, rope.length() - 2, Rope.of("  @Test\n  void b() {}\n"));
    assertThat(Runnables.cached(doc, "Java", more))
        .isEqualTo(Runnables.find("Java", more))
        .hasSize(3);
  }
}
