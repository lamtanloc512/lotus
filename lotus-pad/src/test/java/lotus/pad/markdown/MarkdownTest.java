package lotus.pad.markdown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import java.util.Optional;
import lotus.pad.markdown.Markdown.Break;
import lotus.pad.markdown.Markdown.Fence;
import lotus.pad.markdown.Markdown.Heading;
import lotus.pad.markdown.Markdown.Item;
import lotus.pad.markdown.Markdown.Paragraph;
import lotus.pad.markdown.Markdown.Rule;
import lotus.pad.markdown.Markdown.Span;
import lotus.pad.markdown.Markdown.Text;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Reading what language servers send as hover text. */
class MarkdownTest {

  private static Text text(String s) {
    return Text.plain(s);
  }

  private static Text strong(String s) {
    return new Text(s, true, false, false, Optional.empty());
  }

  private static Text em(String s) {
    return new Text(s, false, true, false, Optional.empty());
  }

  private static Text code(String s) {
    return new Text(s, false, false, true, Optional.empty());
  }

  private static Text link(String s, String to) {
    return new Text(s, false, false, false, Optional.of(to));
  }

  private static List<Span> spans(String markdown) {
    var blocks = Markdown.read(markdown);
    assertThat(blocks).hasSize(1);
    return ((Paragraph) blocks.getFirst()).spans();
  }

  @Example
  void whatJdtlsSendsForAMethod() {
    var blocks =
        Markdown.read(
            "```java\nvoid com.example.Handler.setCommand(String command)\n```\n\n---\n\n"
                + "Source: *[example-support](file:///tmp/example/Handler.java#15)*");
    assertThat(blocks)
        .containsExactly(
            new Fence("java", "void com.example.Handler.setCommand(String command)"),
            new Rule(),
            new Paragraph(
                List.of(
                    text("Source: "),
                    new Text(
                        "example-support",
                        false,
                        true,
                        false,
                        Optional.of("file:///tmp/example/Handler.java#15")))));
  }

  @Example
  void paragraphsAreSeparatedByBlankLinesAndASingleNewlineIsASpace() {
    assertThat(Markdown.read("one\ntwo\n\nthree"))
        .containsExactly(
            new Paragraph(List.of(text("one two"))), new Paragraph(List.of(text("three"))));
  }

  @Example
  void twoSpacesABackslashOrABrTagBreakTheLine() {
    assertThat(spans("a  \nb")).containsExactly(text("a"), new Break(), text("b"));
    assertThat(spans("a\\\nb")).containsExactly(text("a"), new Break(), text("b"));
    assertThat(spans("a<br>b<br/>c"))
        .containsExactly(text("a"), new Break(), text("b"), new Break(), text("c"));
  }

  @Example
  void strongEmphasisAndCodeInline() {
    assertThat(spans("a **b** *c* __d__ _e_ `f` g"))
        .containsExactly(
            text("a "),
            strong("b"),
            text(" "),
            em("c"),
            text(" "),
            strong("d"),
            text(" "),
            em("e"),
            text(" "),
            code("f"),
            text(" g"));
    assertThat(spans("***both***"))
        .containsExactly(new Text("both", true, true, false, Optional.empty()));
    assertThat(spans("**bold *and em* bold**"))
        .containsExactly(
            strong("bold "),
            new Text("and em", true, true, false, Optional.empty()),
            strong(" bold"));
  }

  @Example
  void underscoresInsideWordsAndLoneStarsStayAsWritten() {
    assertThat(spans("snake_case_name and 2 * 3 * 4"))
        .containsExactly(text("snake_case_name and 2 * 3 * 4"));
    assertThat(spans("**unclosed")).containsExactly(text("**unclosed"));
  }

  @Example
  void codeSpansTakeMarkdownCharactersLiterally() {
    assertThat(spans("`a*b*` and ``x ` y``"))
        .containsExactly(code("a*b*"), text(" and "), code("x ` y"));
  }

  @Example
  void aLinkIsItsTextWithAnAddressOnTheSide() {
    assertThat(spans("see [the docs](https://example.com/a_b?c=(1) \"Title\") now"))
        .containsExactly(
            text("see "), link("the docs", "https://example.com/a_b?c=(1)"), text(" now"));
    assertThat(spans("[a **b**](<file:///x y>)"))
        .containsExactly(
            link("a ", "file:///x y"),
            new Text("b", true, false, false, Optional.of("file:///x y")));
    assertThat(spans("<https://example.com>"))
        .containsExactly(link("https://example.com", "https://example.com"));
  }

  @Example
  void imagesShowTheirAlternativeTextOnly() {
    assertThat(spans("![diagram](http://x/y.png)")).containsExactly(text("diagram"));
  }

  @Example
  void brokenLinksStayAsWritten() {
    assertThat(spans("[not a link] and [also (not"))
        .containsExactly(text("[not a link] and [also (not"));
  }

  @Example
  void escapesAndEntities() {
    assertThat(spans("\\*literal\\* &lt;T&gt; a&nbsp;b &amp; &#65;"))
        .containsExactly(text("*literal* <T> a b & A"));
  }

  @Example
  void headingsListsAndQuotes() {
    assertThat(Markdown.read("# Title\n- one\n  more\n* two\n  - inner\n1. first\n\n> quoted"))
        .containsExactly(
            new Heading(1, List.of(text("Title"))),
            new Item(0, "\u2022", List.of(text("one more"))),
            new Item(0, "\u2022", List.of(text("two"))),
            new Item(1, "\u2022", List.of(text("inner"))),
            new Item(0, "1.", List.of(text("first"))),
            new Markdown.Quote(List.of(new Paragraph(List.of(text("quoted"))))));
  }

  @Example
  void aQuoteHoldsBlocksAndQuotesNest() {
    assertThat(Markdown.read("> # Note\n> - one\n> > deeper\nlazy\n\nafter"))
        .containsExactly(
            new Markdown.Quote(
                List.of(
                    new Heading(1, List.of(text("Note"))),
                    new Item(0, "\u2022", List.of(text("one"))),
                    new Markdown.Quote(List.of(new Paragraph(List.of(text("deeper lazy"))))))),
            new Paragraph(List.of(text("after"))));
  }

  @Example
  void aPipeTableHasAHeaderAndRowsAsWideAsIt() {
    var blocks =
        Markdown.read(
            "Files:\n"
                + "| File | Lines |\n"
                + "|:-----|------:|\n"
                + "| `a|b` | **3** |\n"
                + "| c |\n"
                + "| d | 4 | extra |\n\n"
                + "end");
    assertThat(blocks).hasSize(3);
    var table = (Markdown.Table) blocks.get(1);
    assertThat(table.header())
        .extracting(c -> Markdown.shown(c.spans()))
        .containsExactly("File", "Lines");
    assertThat(table.rows()).hasSize(3).allSatisfy(r -> assertThat(r).hasSize(2));
    assertThat(table.rows().getFirst().getFirst().spans()).containsExactly(code("a|b"));
    assertThat(table.rows().getFirst().get(1).spans()).containsExactly(strong("3"));
    assertThat(table.rows().get(1).get(1).spans()).isEmpty();
  }

  @Property
  void aFenceKeepsItsCodeExactly(@ForAll("code") String code, @ForAll("plain") String before) {
    var blocks = Markdown.read(before + "\n\n```java\n" + code + "\n```\n\n" + before);
    assertThat(blocks).contains(new Fence("java", code));
  }

  @Property
  void everyPrefixOfAReplyReadsAndAStreamingFenceIsCodeAlready(
      @ForAll("code") String code, @ForAll("plain") String text) {
    var reply = text + "\n\n```\n" + code + "\n```";
    for (int n = 0; n <= reply.length(); n++) {
      int end = n;
      assertThatCode(() -> Markdown.read(reply.substring(0, end))).doesNotThrowAnyException();
    }
    assertThat(Markdown.read(reply.substring(0, text.length() + 6 + code.length())))
        .contains(new Fence("", code));
    assertThat(Markdown.read(reply)).contains(new Fence("", code));
  }

  @Property(tries = 300)
  void theCachedReadingIsTheReading(@ForAll("markdownish") String text) {
    assertThat(Markdown.cached(text)).isEqualTo(Markdown.read(text));
    assertThat(Markdown.cached(text)).isEqualTo(Markdown.read(text));
  }

  @Property
  void tableRowsAreAsWideAsTheHeader(
      @ForAll("plain") String a,
      @ForAll("plain") String b,
      @ForAll @IntRange(min = 0, max = 4) int cells) {
    var row = "|" + (" " + b + " |").repeat(cells);
    var table =
        (Markdown.Table) Markdown.read("| " + a + " | " + b + " |\n|---|---|\n" + row).getFirst();
    assertThat(table.rows()).hasSize(1);
    assertThat(table.rows().getFirst()).hasSize(2);
  }

  @Provide
  Arbitrary<String> code() {
    var line =
        Arbitraries.strings()
            .withChars("abc xyz{}();=*_#>-|[]`\\\t")
            .ofMaxLength(20)
            .filter(l -> !l.strip().startsWith("```"));
    return line.list()
        .ofMinSize(1)
        .ofMaxSize(6)
        .map(l -> String.join("\n", l))
        .filter(c ->
            !c.isBlank()
                && c.equals(c.stripTrailing())
                && !c.startsWith(" ")
                && !c.startsWith("\t"));
  }

  @Example
  void anUnclosedFenceRunsToTheEndAndATildeFenceWorks() {
    assertThat(Markdown.read("~~~py\nx = 1\n\ny = 2"))
        .containsExactly(new Fence("py", "x = 1\n\ny = 2"));
    assertThat(Markdown.read("```\n```")).isEmpty();
  }

  @Example
  void aFenceKeepsItsIndentationBeyondTheFences() {
    assertThat(Markdown.read("  ```java\n  if (x) {\n      y();\n  }\n  ```"))
        .containsExactly(new Fence("java", "if (x) {\n    y();\n}"));
  }

  @Example
  void rulesAreRecognisedInAllThreeForms() {
    assertThat(Markdown.read("---\n***\n___\n* * *")).containsOnly(new Rule()).hasSize(4);
  }

  @Example
  void nothingAndBlankReadAsNoBlocks() {
    assertThat(Markdown.read("")).isEmpty();
    assertThat(Markdown.read(" \n\n  ")).isEmpty();
  }

  @Property(tries = 2000)
  void readingNeverThrows(@ForAll("markdownish") String text) {
    assertThatCode(() -> Markdown.shownBlocks(Markdown.read(text))).doesNotThrowAnyException();
  }

  @Property(tries = 500)
  void anyStringReadsWithoutThrowing(@ForAll String text) {
    assertThatCode(() -> Markdown.read(text)).doesNotThrowAnyException();
  }

  @Property
  void textWithoutMarkdownCharactersIsOneParagraphOfThatText(@ForAll("plain") String text) {
    assertThat(Markdown.read(text)).containsExactly(new Paragraph(List.of(Text.plain(text))));
  }

  @Property
  void aLinksAddressIsNeverShown(
      @ForAll("plain") String before,
      @ForAll("plain") String label,
      @ForAll("plain") String after,
      @ForAll("plain") String path) {
    var address = "file:///@" + path.replace(' ', '_') + "#15";
    var blocks = Markdown.read(before + " [" + label + "](" + address + ") " + after);
    assertThat(Markdown.shownBlocks(blocks)).doesNotContain("@").doesNotContain("file:");
    var linked =
        ((Paragraph) blocks.getFirst())
            .spans().stream()
                .filter(s -> s instanceof Text t && t.link().isPresent())
                .map(s -> (Text) s)
                .toList();
    assertThat(linked).hasSize(1);
    assertThat(linked.getFirst().link()).contains(address);
    assertThat(linked.getFirst().text().toString()).isEqualTo(label);
  }

  @Provide
  Arbitrary<String> plain() {
    var word =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withCharRange('A', 'Z')
            .ofMinLength(1)
            .ofMaxLength(8);
    var sep = Arbitraries.of(" ", " ", ", ", ". ", "; ");
    return Arbitraries.integers()
        .between(1, 6)
        .flatMap(n ->
            word.list()
                .ofSize(n)
                .flatMap(ws ->
                    sep.list()
                        .ofSize(n)
                        .map(seps -> {
                          var s = new StringBuilder();
                          for (int i = 0; i < n; i++) {
                            s.append(ws.get(i));
                            if (i < n - 1) {
                              s.append(seps.get(i));
                            }
                          }
                          return s.toString();
                        })));
  }

  @Provide
  Arbitrary<String> markdownish() {
    var pieces =
        Arbitraries.of(
            "*",
            "**",
            "_",
            "__",
            "`",
            "``",
            "```",
            "~~~",
            "[",
            "]",
            "(",
            ")",
            "![",
            "](",
            "<",
            ">",
            "<br>",
            "\\",
            "\n",
            "\n\n",
            "  \n",
            "#",
            "# ",
            "- ",
            "1. ",
            "> ",
            "---",
            "&",
            "&amp;",
            "&#x41;",
            " ",
            "a",
            "word",
            "http://x",
            "\"",
            "'");
    return pieces.list().ofMaxSize(40).map(l -> String.join("", l));
  }

  @Example
  void aTextEndsInAFenceOnlyWhileItsLastFenceIsOpen() {
    assertThat(Markdown.endsInFence("Text\n\n```mermaid\nflowchart LR")).isTrue();
    assertThat(Markdown.endsInFence("```\na\n```")).isFalse();
    assertThat(Markdown.endsInFence("~~~~py\nx\n~~~\ny")).isTrue();
    assertThat(Markdown.endsInFence("```\na\n```\n\n```js\nb\n```\n")).isFalse();
    assertThat(Markdown.endsInFence("Plain text")).isFalse();
  }
}
