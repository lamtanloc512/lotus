package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** {@link HtmlText}: what a page reads as, and the laws that hold for any input. */
class HtmlTextTest {

  @Example
  void aPageReadsTitleFirstThenBody() {
    var html =
        """
        <!DOCTYPE html><html><head><title>  Docs &amp; Guides </title><meta charset="utf-8">
        <style>body { color: red }</style><script>var secret = "head";</script></head>
        <body><h1>Welcome</h1><p>Read the <a href="https://example.com/guide">guide</a> now.</p>
        <script>alert("hidden")</script><noscript>enable js</noscript>
        <svg><text>vector</text></svg>
        <ul><li>one</li><li>two</li></ul></body></html>\
        """;
    assertThat(HtmlText.toText(html))
        .isEqualTo(
            """
            Docs & Guides

            Welcome

            Read the guide (https://example.com/guide) now.

            - one
            - two\
            """);
  }

  @Example
  void linksShowTheirAddressOnlyWhenItIsAbsoluteAndDiffers() {
    assertThat(HtmlText.toText("<a href='https://x.org/a'>https://x.org/a</a>"))
        .isEqualTo("https://x.org/a");
    assertThat(HtmlText.toText("<a href='https://x.org/a/'>https://x.org/a</a>"))
        .isEqualTo("https://x.org/a");
    assertThat(HtmlText.toText("<a href='/docs'>docs</a>")).isEqualTo("docs");
    assertThat(HtmlText.toText("<a href='mailto:a@b.c'>mail</a>")).isEqualTo("mail");
    assertThat(HtmlText.toText("<a href='javascript:void(0)'>click</a>")).isEqualTo("click");
    assertThat(HtmlText.toText("<a name='top'>anchor</a>")).isEqualTo("anchor");
    assertThat(HtmlText.toText("<a href='http://x.org/?a=1&amp;b=2'>site</a>"))
        .isEqualTo("site (http://x.org/?a=1&b=2)");
    assertThat(HtmlText.toText("<a href='https://x.org/'><img src=logo.png></a>")).isEmpty();
  }

  @Example
  void aLinkAroundABlockKeepsItsAddressWithItsText() {
    assertThat(HtmlText.toText("<a href=\"https://x.org\"><div>Card</div></a><p>next</p>"))
        .isEqualTo("Card (https://x.org)\n\nnext");
  }

  @Example
  void orderedListsCountAndNestedListsIndent() {
    assertThat(HtmlText.toText("<ol><li>a<ul><li>b</li></ul></li><li>c</li></ol>"))
        .isEqualTo("1. a\n  - b\n2. c");
  }

  @Example
  void aParagraphInAListItemStaysOnTheItemsLine() {
    assertThat(HtmlText.toText("<ul><li><p>text</p></li><li><div>more</div></li></ul>"))
        .isEqualTo("- text\n- more");
  }

  @Example
  void breaksAndBlocks() {
    assertThat(HtmlText.toText("a<br>b<br><br>c<div>d</div>e")).isEqualTo("a\nb\n\nc\nd\ne");
    assertThat(
            HtmlText.toText(
                "<table><tr><th>k</th><th>v</th></tr><tr><td>a</td><td>1</td></tr></table>"))
        .isEqualTo("k | v\na | 1");
  }

  @Example
  void preKeepsItsLayoutAndOtherTextCollapses() {
    assertThat(
            HtmlText.toText(
                "<pre>int a;\n    int b;\n\n\n\n  int c;</pre><p>  many    spaces \n here </p>"))
        .isEqualTo("int a;\n    int b;\n\n  int c;\n\nmany spaces here");
  }

  @Example
  void entitiesAreDecoded() {
    assertThat(
            HtmlText.decode(
                "&lt;b&gt; &amp;amp; &quot;q&quot; &#65;&#x42;&#X43; &hellip;&mdash;&copy;&nbsp;|"))
        .isEqualTo("<b> &amp; \"q\" ABC …—© |");
    assertThat(HtmlText.decode("&#x1F600;")).isEqualTo("\uD83D\uDE00");
    assertThat(HtmlText.decode("&#0; &#xD800; &#99999999;")).isEqualTo("\uFFFD \uFFFD &#99999999;");
    assertThat(HtmlText.decode("&unknown; & &; &#; &#xZZ; &amp"))
        .isEqualTo("&unknown; & &; &#; &#xZZ; &amp");
  }

  @Example
  void brokenMarkupIsText() {
    assertThat(HtmlText.toText("1 < 2 and 3 > 2 <3 <")).isEqualTo("1 < 2 and 3 > 2 <3 <");
    assertThat(HtmlText.toText("<p>open<b>bold<div attr=\"unterminated>text"))
        .isEqualTo("openbold");
    assertThat(HtmlText.toText("<!-- never closed text")).isEmpty();
    assertThat(HtmlText.toText("text<script>never closed")).isEqualTo("text");
    assertThat(HtmlText.toText("<head><title>T</title>no body tag, head never closed<body>shown"))
        .isEqualTo("T\n\nshown");
  }

  @Example
  void aHeadWithoutAnEndTagEndsAtTheFirstTagThatCannotBeInIt() {
    assertThat(HtmlText.toText("<html><head><title>T</title><p>text that is kept"))
        .isEqualTo("T\n\ntext that is kept");
    assertThat(
            HtmlText.toText(
                "<head><meta charset=utf-8><link rel=x href=y><base href=/><style>a{}</style>"
                    + "<script>var s;</script><noscript><link href=z></noscript><div>shown</div>"))
        .isEqualTo("shown");
    assertThat(HtmlText.toText("<head><title>T</title><meta name=a><h1>Big</h1>"))
        .isEqualTo("T\n\nBig");
  }

  @Example
  void anEndTagOfARawTextElementNeedsABoundaryAfterItsName() {
    assertThat(HtmlText.toText("<script>var s='</scriptx>'; hidden()</script>ok")).isEqualTo("ok");
    assertThat(HtmlText.toText("<style>a::after{content:'</styles>'}</style>ok")).isEqualTo("ok");
    assertThat(HtmlText.toText("<title>a</titlex>b</title><p>ok")).isEqualTo("a</titlex>b\n\nok");
    assertThat(HtmlText.toText("<script>x</script >ok")).isEqualTo("ok");
    assertThat(HtmlText.toText("<script>x</script\n>ok")).isEqualTo("ok");
    assertThat(HtmlText.toText("<script>x</script/>ok")).isEqualTo("ok");
    assertThat(HtmlText.toText("<script>x</SCRIPT>ok")).isEqualTo("ok");
    assertThat(HtmlText.toText("<script>x</script")).isEmpty();
  }

  @Example
  void aTitleOutsideTheHeadCountsAndOnlyTheFirstOne() {
    assertThat(HtmlText.toText("<title>One</title><p>x</p><title>Two</title>"))
        .isEqualTo("One\n\nx");
    assertThat(HtmlText.toText("<svg><title>icon</title></svg>text")).isEqualTo("text");
  }

  @Example
  void largeBrokenInputsFinishQuickly() throws Exception {
    var size = 2_000_000;
    var inputs =
        List.of(
            "<".repeat(size),
            "<a href=\"".repeat(size / 9),
            "<script>".repeat(size / 8),
            "&".repeat(size),
            "<p>".repeat(size / 3),
            "<ul><li>".repeat(size / 8),
            "<!--".repeat(size / 4),
            "<title>".repeat(size / 7),
            "<pre>\n \n".repeat(size / 8),
            "<svg>".repeat(size / 5),
            "<a href=\"https://x.org\">".repeat(size / 25),
            "&#".repeat(size / 2),
            "<td>".repeat(size / 4));
    for (var input : inputs) {
      long start = System.nanoTime();
      var text =
          CompletableFuture.supplyAsync(() -> HtmlText.toText(input)).get(20, TimeUnit.SECONDS);
      assertThat(text).doesNotContain("\n\n\n");
      assertThat(System.nanoTime() - start)
          .as(input.substring(0, 12))
          .isLessThan(TimeUnit.SECONDS.toNanos(5));
    }
  }

  /** Pieces of markup and text, joined at random: mostly broken, sometimes a page. */
  @Provide
  Arbitrary<String> markup() {
    var pieces =
        List.of(
            "<p>",
            "</p>",
            "<br>",
            "<br/>",
            "<pre>",
            "</pre>",
            "<ul>",
            "<ol>",
            "</ul>",
            "</ol>",
            "<li>",
            "</li>",
            "<a href=\"https://e.org/x?a=1&amp;b=2\">",
            "<a href='/rel'>",
            "<a href=",
            "</a>",
            "<div>",
            "</div>",
            "<table>",
            "<td>",
            "<tr>",
            "<head>",
            "</head>",
            "<body>",
            "<title>",
            "</title>",
            "<svg>",
            "</svg>",
            "<noscript>",
            "</noscript>",
            "<script>",
            "</script>",
            "<style>",
            "</style>",
            "<!--",
            "-->",
            "<!",
            "<",
            ">",
            "&",
            "&amp;",
            "&#10;",
            "&#13;",
            "&#x0A;",
            "&nbsp;",
            "&#9;",
            "\n",
            "\r\n",
            "\r",
            "\t",
            " ",
            "  ",
            "\n\n\n",
            "word",
            "text",
            "é",
            "\uD83D\uDE00",
            "\"",
            "'",
            "=",
            "/",
            ";");
    return Arbitraries.of(pieces).list().ofMaxSize(60).map(l -> String.join("", l));
  }

  @Property
  void neverThrowsForAnyString(@ForAll String any) {
    assertThat(HtmlText.toText(any)).isNotNull();
    assertThat(HtmlText.decode(any)).isNotNull();
  }

  @Property
  void neverThrowsForBrokenMarkup(@ForAll("markup") String html) {
    assertThat(HtmlText.toText(html)).isNotNull();
  }

  @Property
  void noRunOfThreeLineBreaksWhateverTheInput(@ForAll("markup") String html) {
    var text = HtmlText.toText(html);
    assertThat(text).doesNotContain("\n\n\n").doesNotContain("\r");
    assertThat(HtmlText.toText(html + "&#10;&#10;&#10;&#10;<pre>\n\n\n\n</pre>x"))
        .doesNotContain("\n\n\n");
  }

  @Property
  void noLineEndsInASpaceAndTheTextIsNotPadded(@ForAll("markup") String html) {
    var text = HtmlText.toText(html);
    assertThat(text.lines()).noneMatch(l -> l.endsWith(" ") || l.endsWith("\t"));
    assertThat(text).isEqualTo(text.stripTrailing());
  }

  /**
   * A page of generated paragraphs and a script between them: the script's body is nowhere in the
   * text.
   */
  @Provide
  Arbitrary<String> pagesWithAScript() {
    Arbitrary<String> words = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8);
    Arbitrary<String> block =
        Combinators.combine(Arbitraries.of("p", "div", "li", "h2", "span", "td"), words)
            .as((tag, w) -> "<" + tag + ">" + w + "</" + tag + ">");
    Arbitrary<String> script =
        Arbitraries.of("script", "SCRIPT", "Script", "style", "noscript", "svg")
            .map(tag ->
                "<"
                    + tag
                    + " type=\"x\">LEAK_"
                    + "<b>LEAK_&amp; 'x' \"y\" if (a < b && c > d) {}</"
                    + tag
                    + ">");
    return Combinators.combine(block.list().ofMaxSize(8), script, block.list().ofMaxSize(8))
        .as((before, hidden, after) ->
            "<html><head><title>t</title></head><body>"
                + String.join("", before)
                + hidden
                + String.join("", after)
                + "</body></html>");
  }

  @Property
  void aScriptsBodyNeverReachesTheText(@ForAll("pagesWithAScript") String page) {
    assertThat(HtmlText.toText(page))
        .doesNotContain("LEAK_")
        .doesNotContain("if (a")
        .doesNotContain("<script");
  }

  @Property
  void decodingLeavesTextWithoutAmpersandsAlone(@ForAll String s) {
    var plain = s.replace("&", "");
    assertThat(HtmlText.decode(plain)).isEqualTo(plain);
  }

  @Property
  void textAfterAnUnclosedHeadIsShownWhateverTheHeadHolds(
      @ForAll("headElements") List<String> head,
      @ForAll("bodyTags") String tag,
      @ForAll("words") String word) {
    var page = "<html><head>" + String.join("", head) + "<" + tag + ">" + word;
    assertThat(HtmlText.toText(page)).endsWith(word);
  }

  @Property
  void aScriptEndsOnlyAtAnEndTagWithABoundary(
      @ForAll("words") String suffix, @ForAll("words") String after) {
    var page = "<script>LEAK</script" + suffix + ">LEAK2</script>" + after;
    assertThat(HtmlText.toText(page)).isEqualTo(after);
  }

  @Provide
  Arbitrary<List<String>> headElements() {
    return Arbitraries.of(
            "<title>t</title>",
            "<meta charset=utf-8>",
            "<link rel=a href=b>",
            "<base href=/>",
            "<style>a{}</style>",
            "<script>var x;</script>")
        .list()
        .ofMaxSize(5);
  }

  @Provide
  Arbitrary<String> bodyTags() {
    return Arbitraries.of("p", "div", "h1", "span", "ul", "table", "a href=x", "article");
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8);
  }
}
