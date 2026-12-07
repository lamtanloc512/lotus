package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Result;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** TextMate themes: reading both file formats back, and how selectors pick a rule. */
class SyntaxThemeTest {

  private static final Color RED = Color.rgb(200, 0, 0);
  private static final Color BLUE = Color.rgb(0, 0, 200);
  private static final Color GREEN = Color.rgb(0, 150, 0);

  // ---- reading files: what is written is read back --------------------------------------------

  @Provide
  Arbitrary<SyntaxTheme> themes() {
    var part =
        Arbitraries.of(
            "comment",
            "string",
            "quoted",
            "double",
            "keyword",
            "control",
            "entity",
            "name",
            "type",
            "constant",
            "numeric",
            "source",
            "java",
            "markup",
            "heading",
            "meta",
            "tag");
    var scope = part.list().ofMinSize(1).ofMaxSize(4).map(l -> String.join(".", l));
    var selector = scope.list().ofMinSize(1).ofMaxSize(2).map(l -> String.join(" ", l));
    var colour =
        Arbitraries.integers()
            .between(0, 0xFFFFFF)
            .flatMap(rgb -> Arbitraries.of(255, 128, 0).map(a -> new Color(a << 24 | rgb)));
    var rule =
        Combinators.combine(
                selector.list().ofMinSize(1).ofMaxSize(3),
                colour.optional(),
                Arbitraries.of(FontWeight.BOLD, FontWeight.REGULAR).optional(),
                Arbitraries.of(true, false).optional())
            .as(SyntaxTheme.Rule::new)
            .filter(r -> r.color().isPresent() || r.weight().isPresent() || r.italic().isPresent())
            .map(r ->
                r.weight().isPresent() || r.italic().isEmpty()
                    ? r
                    : new SyntaxTheme.Rule(
                        r.selectors(), r.color(), Optional.of(FontWeight.REGULAR), r.italic()))
            .map(r ->
                r.italic().isPresent() || r.weight().isEmpty()
                    ? r
                    : new SyntaxTheme.Rule(
                        r.selectors(), r.color(), r.weight(), Optional.of(false)));
    var name =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .withChars(" <>&\"'é".toCharArray())
            .ofMaxLength(20);
    return Combinators.combine(
            name,
            rule.list().ofMaxSize(8),
            colour.optional(),
            colour.optional(),
            colour.optional(),
            colour.optional())
        .as(SyntaxTheme::new);
  }

  @Property(tries = 300)
  void aTmThemeReadsBackAsWritten(@ForAll("themes") SyntaxTheme theme) {
    assertThat(SyntaxTheme.parse(tmTheme(theme))).isEqualTo(Result.ok(theme));
  }

  @Property(tries = 300)
  void aVsCodeThemeReadsBackAsWritten(@ForAll("themes") SyntaxTheme theme) {
    assertThat(SyntaxTheme.parse(vsCode(theme))).isEqualTo(Result.ok(theme));
  }

  private static String hex(Color c) {
    int a = c.argb() >>> 24;
    return String.format("#%06X", c.argb() & 0xFFFFFF) + (a == 255 ? "" : String.format("%02x", a));
  }

  private static String fontStyle(SyntaxTheme.Rule r) {
    var parts = new ArrayList<String>();
    if (r.weight().orElse(FontWeight.REGULAR) == FontWeight.BOLD) {
      parts.add("bold");
    }
    if (r.italic().orElse(false)) {
      parts.add("italic");
    }
    return String.join(" ", parts);
  }

  private static String xml(String s) {
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }

  /** As TextMate writes them: a global settings entry first, then one dict per rule. */
  static String tmTheme(SyntaxTheme t) {
    var b =
        new StringBuilder(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
                <plist version="1.0">
                <dict>
                  <!-- written by the test -->
                  <key>name</key><string>\
                """)
            .append(xml(t.name()))
            .append("</string>\n  <key>settings</key>\n  <array>\n");
    b.append("    <dict><key>settings</key><dict>\n");
    t.foreground()
        .ifPresent(c ->
            b.append("      <key>foreground</key><string>").append(hex(c)).append("</string>\n"));
    t.background()
        .ifPresent(c ->
            b.append("      <key>background</key><string>").append(hex(c)).append("</string>\n"));
    t.selection()
        .ifPresent(c ->
            b.append("      <key>selection</key><string>").append(hex(c)).append("</string>\n"));
    t.guides()
        .ifPresent(
            c -> b.append("      <key>guide</key><string>").append(hex(c)).append("</string>\n"));
    b.append("    </dict></dict>\n");
    for (var r : t.rules()) {
      b.append(
              "    <dict>\n"
                  + "      <key>name</key><string>rule</string>\n"
                  + "      <key>scope</key><string>")
          .append(xml(String.join(", ", r.selectors())))
          .append("</string>\n      <key>settings</key>\n      <dict>\n");
      r.color()
          .ifPresent(c ->
              b.append("        <key>foreground</key><string>")
                  .append(hex(c))
                  .append("</string>\n"));
      if (r.weight().isPresent() || r.italic().isPresent()) {
        b.append("        <key>fontStyle</key><string>").append(fontStyle(r)).append("</string>\n");
      }
      b.append("      </dict>\n    </dict>\n");
    }
    return b.append("  </array>\n</dict>\n</plist>\n").toString();
  }

  private static String json(String s) {
    return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  /** As VS Code writes them, with a comment and trailing commas; scopes as arrays or strings. */
  static String vsCode(SyntaxTheme t) {
    var b =
        new StringBuilder("{\n  // written by the test\n  \"name\": ")
            .append(json(t.name()))
            .append(",\n");
    b.append("  \"colors\": {\n");
    t.foreground()
        .ifPresent(c -> b.append("    \"editor.foreground\": \"").append(hex(c)).append("\",\n"));
    t.background()
        .ifPresent(c -> b.append("    \"editor.background\": \"").append(hex(c)).append("\",\n"));
    t.selection()
        .ifPresent(
            c -> b.append("    \"editor.selectionBackground\": \"").append(hex(c)).append("\",\n"));
    t.guides()
        .ifPresent(c ->
            b.append("    \"editorIndentGuide.background\": \"").append(hex(c)).append("\",\n"));
    b.append("  },\n  \"tokenColors\": [\n");
    int i = 0;
    for (var r : t.rules()) {
      var scope =
          i++ % 2 == 0
              ? json(String.join(",", r.selectors()))
              : "["
                  + String.join(", ", r.selectors().stream().map(SyntaxThemeTest::json).toList())
                  + "]";
      b.append("    { \"scope\": ").append(scope).append(", \"settings\": { ");
      r.color().ifPresent(c -> b.append("\"foreground\": \"").append(hex(c)).append("\", "));
      if (r.weight().isPresent() || r.italic().isPresent()) {
        b.append("\"fontStyle\": ").append(json(fontStyle(r))).append(", ");
      }
      b.append("} },\n");
    }
    return b.append("  ],\n}\n").toString();
  }

  // ---- matching ---------------------------------------------------------------------------------

  private static SyntaxTheme theme(SyntaxTheme.Rule... rules) {
    return new SyntaxTheme(
        "t",
        List.of(rules),
        Optional.empty(),
        Optional.empty(),
        Optional.empty(),
        Optional.empty());
  }

  @Provide
  Arbitrary<String> tails() {
    return Arbitraries.of("double", "single", "triple.java", "other")
        .list()
        .ofMaxSize(2)
        .map(l -> l.isEmpty() ? "" : "." + String.join(".", l));
  }

  /** The longer match wins whatever the order of the rules; a tie goes to the later rule. */
  @Property(tries = 100)
  void theMostSpecificRuleWinsInAnyOrder(@ForAll("tails") String tail, @ForAll boolean reversed) {
    var general = SyntaxTheme.Rule.of("string", RED);
    var specific = SyntaxTheme.Rule.of("string.quoted", BLUE);
    var t = reversed ? theme(specific, general) : theme(general, specific);
    assertThat(t.style("string.quoted" + tail).color()).contains(BLUE);
    assertThat(t.style("string.unquoted" + tail).color()).contains(RED);
    assertThat(t.style("stringy").color()).isEmpty(); // whole dotted parts only
    assertThat(
            theme(SyntaxTheme.Rule.of("string", RED), SyntaxTheme.Rule.of("string", BLUE))
                .style("string" + tail)
                .color())
        .contains(BLUE);
  }

  @Example
  void contextAndExclusionNarrowARule() {
    var t =
        theme(
            SyntaxTheme.Rule.of("string", RED),
            SyntaxTheme.Rule.of("source.python string", BLUE),
            SyntaxTheme.Rule.of("comment - comment.block.documentation", GREEN));
    assertThat(t.style("source.python", "string.quoted").color()).contains(BLUE);
    assertThat(t.style("source.java", "string.quoted").color()).contains(RED);
    assertThat(t.style("comment.line").color()).contains(GREEN);
    assertThat(t.style("comment.block.documentation").color()).isEmpty();
  }

  @Example
  void eachPropertyComesFromTheMostSpecificRuleThatSetsIt() {
    var t =
        theme(
            SyntaxTheme.Rule.of("keyword", RED).weight(FontWeight.BOLD),
            SyntaxTheme.Rule.of("keyword.control", BLUE));
    assertThat(t.style("keyword.control.java"))
        .isEqualTo(Style.empty().color(BLUE).fontWeight(FontWeight.BOLD));
  }

  @Example
  void shortColoursExpandAndJunkIsNoColour() {
    assertThat(SyntaxTheme.colour("#abc")).contains(Color.rgb(0xaa, 0xbb, 0xcc));
    assertThat(SyntaxTheme.colour("#abc8")).contains(Color.rgba(0xaa, 0xbb, 0xcc, 0x88));
    assertThat(SyntaxTheme.colour("#12345")).isEmpty();
    assertThat(SyntaxTheme.colour("red")).isEmpty();
  }

  @Example
  void brokenFilesSayWhy() {
    assertThat(SyntaxTheme.parse("{ \"name\": ")).isInstanceOf(Result.Err.class);
    assertThat(SyntaxTheme.parse("<plist><dict><key>x</key>")).isInstanceOf(Result.Err.class);
    assertThat(
            SyntaxTheme.parse("{\"tokenColors\": \"./other.json\"}").<String>fold(t -> "", e -> e))
        .contains("another file");
  }

  @Example
  void theAuvyxDefaultUsesOnlyThemeTokens() {
    for (var t : List.of(Theme.light(), Theme.dark())) {
      var syntax = SyntaxTheme.of(t);
      assertThat(syntax.style("source.java", "keyword.control").color()).contains(t.info());
      assertThat(syntax.style("string.quoted.double").color()).contains(t.success());
      assertThat(syntax.style("comment.line.double-slash").italic()).contains(true);
      assertThat(syntax.style("constant.numeric").color()).contains(t.warning());
    }
  }
}
