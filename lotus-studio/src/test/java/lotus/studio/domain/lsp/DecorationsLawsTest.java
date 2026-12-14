package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import lotus.api.Rope;
import lotus.studio.domain.settings.Options;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A server's inlay hints and semantic tokens placed in a text and carried through edits ({@link
 * Decorations}). Laws: placed hints are sorted and inside the text; placed marks are sorted, not
 * overlapping and each on one line; every hint and mark an edit keeps stands before the same
 * character (hints) or over the same characters (marks) as before; a text that did not change keeps
 * them all and their freshness; with both switches off nothing is asked; a document no longer open
 * is dropped; the lines asked around an editor's top cover what it shows, inside the text, and the
 * span asked of them is within the text; a stale entry keeps its answers, asks nothing, and making
 * it stale again changes nothing.
 */
class DecorationsLawsTest {

  record Case(
      String text, List<Lsp.Hint> hints, List<Lsp.Token> tokens, int from, int to, String with) {}

  @net.jqwik.api.Example
  void aKeywordKeepsItsColourWhateverTheServerCallsIt() {
    var text = Rope.of("var x = 1;\n");
    var answer =
        new Decorations.Answer(
            List.of(),
            List.of(
                new Lsp.Token(0, 0, 3, "class", List.of()),
                new Lsp.Token(0, 4, 1, "variable", List.of())));
    var lines = new Decorations.Lines(0, 1);
    var keyed = Decorations.placed(text, answer, lines, java.util.Set.of("var", "int"));
    assertThat(keyed.marks()).extracting(Decorations.Mark::start).containsExactly(4);
    var plain = Decorations.placed(text, answer, lines);
    assertThat(plain.marks()).extracting(Decorations.Mark::start).containsExactly(0, 4);
  }

  @Property(tries = 400)
  void placedHintsAndMarksAreSortedInsideAndOnOneLine(@ForAll("cases") Case c) {
    var text = Rope.of(c.text());
    var e = Decorations.placed(text, new Decorations.Answer(c.hints(), c.tokens()));
    assertThat(e.fresh()).isTrue();
    assertThat(e.asking()).isEmpty();
    int reached = 0;
    for (var k : e.marks()) {
      assertThat(k.start()).isGreaterThanOrEqualTo(reached);
      assertThat(k.end()).isGreaterThan(k.start()).isLessThanOrEqualTo(text.length());
      assertThat(c.text().substring(k.start(), k.end())).doesNotContain("\n");
      reached = k.end();
    }
    int at = 0;
    for (var h : e.hints()) {
      assertThat(h.at()).isBetween(at, text.length());
      at = h.at();
    }
  }

  @Property(tries = 400)
  void whatAnEditKeepsStaysOnTheSameCharacters(@ForAll("cases") Case c) {
    var before = Rope.of(c.text());
    var e = Decorations.placed(before, new Decorations.Answer(c.hints(), c.tokens()));
    var afterText = c.text().substring(0, c.from()) + c.with() + c.text().substring(c.to());
    var after = Rope.of(afterText);
    var moved = e.moved(after);
    assertThat(moved.text()).isSameAs(after);
    var oldHints = new ArrayList<String>();
    for (var h : e.hints()) {
      oldHints.add(h.hint().label() + "@" + at(c.text(), h.at()));
    }
    for (var h : moved.hints()) {
      assertThat(h.at()).isBetween(0, after.length());
      assertThat(oldHints).contains(h.hint().label() + "@" + at(afterText, h.at()));
    }
    var oldMarks =
        e.marks().stream()
            .map(k -> k.scope() + ":" + c.text().substring(k.start(), k.end()))
            .toList();
    for (var k : moved.marks()) {
      assertThat(oldMarks).contains(k.scope() + ":" + afterText.substring(k.start(), k.end()));
    }
    if (afterText.equals(c.text())) {
      assertThat(moved.hints()).isEqualTo(e.hints());
      assertThat(moved.marks()).isEqualTo(e.marks());
      assertThat(moved.fresh()).isTrue();
    } else {
      assertThat(moved.fresh()).isFalse();
    }
  }

  @Property(tries = 200)
  void theSameTextInstanceKeepsTheEntry(@ForAll("cases") Case c) {
    var text = Rope.of(c.text());
    var e = Decorations.placed(text, new Decorations.Answer(c.hints(), c.tokens()));
    assertThat(e.moved(text)).isSameAs(e);
  }

  @Example
  void withBothSwitchesOffNothingIsAsked() {
    var off =
        Decorations.Flags.of(
            Options.NONE
                .with("inlay_hints.enabled", "false")
                .with("semantic_tokens.enabled", "false"));
    assertThat(off.asks()).isFalse();
    for (var kind : Lsp.HintKind.values()) {
      assertThat(off.shows(kind)).isFalse();
    }
    var on = Decorations.Flags.of(Options.NONE);
    assertThat(on.asks()).isTrue();
    assertThat(on.shows(Lsp.HintKind.TYPE)).isTrue();
    var noTypes = Decorations.Flags.of(Options.NONE.with("inlay_hints.show_type_hints", "false"));
    assertThat(noTypes.shows(Lsp.HintKind.TYPE)).isFalse();
    assertThat(noTypes.shows(Lsp.HintKind.PARAMETER)).isTrue();
  }

  @Example
  void scopesNameWhatTheHighlighterDoesNotColour() {
    assertThat(Decorations.scope("parameter", List.of())).contains("variable.parameter");
    assertThat(Decorations.scope("variable", List.of("readonly")))
        .contains("variable.other.constant");
    assertThat(Decorations.scope("keyword", List.of())).isEmpty();
    assertThat(Decorations.scope("comment", List.of())).isEmpty();
  }

  @Example
  void aDocumentNoLongerOpenIsDropped() {
    var a = Path.of("/p/A.java");
    var b = Path.of("/p/B.java");
    var e = Decorations.Entry.empty(Rope.of("x"));
    var d = Decorations.NONE.with(a, e, Set.of(a)).with(b, e, Set.of(b));
    assertThat(d.of(a)).isEmpty();
    assertThat(d.of(b)).contains(e);
  }

  private static String at(String text, int i) {
    return i < text.length() ? String.valueOf(text.charAt(i)) : "end";
  }

  @Property(tries = 400)
  void theWindowCoversWhatTheEditorShowsInsideTheText(
      @ForAll("cases") Case c, @ForAll @net.jqwik.api.constraints.IntRange(max = 5000) int top) {
    var text = Rope.of(c.text().repeat(1 + top % 300));
    var lines = Decorations.window(top, text);
    assertThat(lines.to()).isLessThanOrEqualTo(text.lineCount());
    assertThat(lines.to() - lines.from())
        .isLessThanOrEqualTo(Decorations.SCREEN + 2 * Decorations.MARGIN);
    var e = Decorations.placed(text, new Decorations.Answer(List.of(), List.of()), lines);
    assertThat(e.covers(top)).isTrue();
    var span = Decorations.span(lines, text);
    var end = Lsp.posInLines(text, text.length());
    assertThat(span.start().line()).isLessThanOrEqualTo(span.end().line());
    assertThat(span.end().line()).isLessThanOrEqualTo(end.line());
  }

  @Property(tries = 200)
  void aStaleEntryKeepsItsAnswersAndAsksNothing(@ForAll("cases") Case c) {
    var text = Rope.of(c.text());
    var e =
        Decorations.placed(text, new Decorations.Answer(c.hints(), c.tokens()))
            .asking(java.util.Optional.of(text));
    var docs = Decorations.NONE.with(Path.of("/a"), e, Set.of(Path.of("/a"))).stale();
    var stale = docs.of(Path.of("/a")).orElseThrow();
    assertThat(stale.fresh()).isFalse();
    assertThat(stale.asking()).isEmpty();
    assertThat(stale.hints()).isEqualTo(e.hints());
    assertThat(stale.marks()).isEqualTo(e.marks());
    assertThat(docs.stale()).isSameAs(docs);
  }

  @Provide
  Arbitrary<Case> cases() {
    var text = Arbitraries.strings().withChars("ab \n").ofMaxLength(40);
    return text.flatMap(t -> {
      int lines = (int) t.chars().filter(ch -> ch == '\n').count() + 1;
      var hint =
          Combinators.combine(
                  Arbitraries.integers().between(0, lines),
                  Arbitraries.integers().between(0, 12),
                  Arbitraries.strings().alpha().ofMaxLength(4),
                  Arbitraries.of(Lsp.HintKind.class))
              .as((l, ch, label, kind) ->
                  new Lsp.Hint(new Lsp.Pos(l, ch), label, kind, false, false));
      var token =
          Combinators.combine(
                  Arbitraries.integers().between(0, lines),
                  Arbitraries.integers().between(0, 12),
                  Arbitraries.integers().between(0, 6),
                  Arbitraries.of("variable", "parameter", "keyword", "function"))
              .as((l, ch, n, type) -> new Lsp.Token(l, ch, n, type, List.of()));
      var cut = Arbitraries.integers().between(0, t.length()).list().ofSize(2);
      return Combinators.combine(
              hint.list().ofMaxSize(6),
              token.list().ofMaxSize(8),
              cut,
              Arbitraries.strings().withChars("ab\n").ofMaxLength(3))
          .as((hs, ts, ends, with) ->
              new Case(
                  t,
                  hs,
                  sorted(ts),
                  Math.min(ends.get(0), ends.get(1)),
                  Math.max(ends.get(0), ends.get(1)),
                  with));
    });
  }

  private static List<Lsp.Token> sorted(List<Lsp.Token> tokens) {
    var out = new ArrayList<>(tokens);
    out.sort(Comparator.comparingInt(Lsp.Token::line).thenComparingInt(Lsp.Token::character));
    return out;
  }
}
