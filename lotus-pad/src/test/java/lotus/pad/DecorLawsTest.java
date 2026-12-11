package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lotus.api.Rope;
import lotus.core.Lines;
import lotus.pad.lsp.Lsp;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The servers' answers placed in a text and carried through edits. Laws: placed marks are sorted,
 * not overlapping and each on one line; every hint and mark an edit keeps stands before the same
 * character (hints) or over the same characters (marks) as before; a text that did not change keeps
 * them all; a folding range wholly before or after an edit heads and ends on the same lines of text
 * as before.
 */
class DecorLawsTest {

  record Case(
      String text, List<Lsp.Hint> hints, List<Lsp.Token> tokens, int from, int to, String with) {}

  @Property(tries = 400)
  void placedMarksAreSortedApartAndOnOneLine(@ForAll("cases") Case c) {
    var text = Rope.of(c.text());
    var e = Decor.placed(text, new Decor.Answer(c.hints(), c.tokens()));
    int reached = 0;
    for (var k : e.marks()) {
      assertThat(k.start()).isGreaterThanOrEqualTo(reached);
      assertThat(k.end()).isGreaterThan(k.start()).isLessThanOrEqualTo(text.length());
      assertThat(c.text().substring(k.start(), k.end())).doesNotContain("\n");
      reached = k.end();
    }
    for (var h : e.hints()) {
      assertThat(h.at()).isBetween(0, text.length());
    }
  }

  @Property(tries = 400)
  void whatAnEditKeepsStaysOnTheSameCharacters(@ForAll("cases") Case c) {
    var before = Rope.of(c.text());
    var e = Decor.placed(before, new Decor.Answer(c.hints(), c.tokens()));
    var afterText = c.text().substring(0, c.from()) + c.with() + c.text().substring(c.to());
    var after = Rope.of(afterText);
    var moved = e.moved(after);
    assertThat(moved.text()).isSameAs(after);
    var oldHints = new ArrayList<String>();
    for (var h : e.hints()) {
      oldHints.add(h.hint().label() + "@" + at(c.text(), h.at()));
    }
    for (var h : moved.hints()) {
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
    }
  }

  private static String at(String text, int i) {
    return i < text.length() ? String.valueOf(text.charAt(i)) : "end";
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
                  Arbitraries.strings().alpha().ofMaxLength(4))
              .as((l, ch, label) ->
                  new Lsp.Hint(new Lsp.Pos(l, ch), label, Lsp.HintKind.TYPE, false, false));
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

  /** Numbered lines, folding ranges over them, and an edit. */
  record Folded(int lines, List<Lsp.Folding> folds, int from, int to, String with) {
    String text() {
      var b = new StringBuilder();
      for (int i = 0; i < lines; i++) {
        b.append(i == 0 ? "" : "\n").append("line ").append(i);
      }
      return b.toString();
    }
  }

  @Provide
  Arbitrary<Folded> folded() {
    return Arbitraries.integers()
        .between(2, 40)
        .flatMap(n -> {
          var fold =
              Combinators.combine(
                      Arbitraries.integers().between(0, n - 2),
                      Arbitraries.integers().between(1, 10))
                  .as((h, k) -> new Lsp.Folding(h, Math.min(n - 1, h + k)));
          int length = new Folded(n, List.of(), 0, 0, "").text().length();
          var cut = Arbitraries.integers().between(0, length).list().ofSize(2);
          return Combinators.combine(
                  fold.list().ofMaxSize(10),
                  cut,
                  Arbitraries.strings().withChars("x\n").ofMaxLength(4))
              .as((fs, ends, with) ->
                  new Folded(
                      n,
                      fs,
                      Math.min(ends.get(0), ends.get(1)),
                      Math.max(ends.get(0), ends.get(1)),
                      with));
        });
  }

  @Property(tries = 400)
  void foldingRangesOutsideAnEditStayOnTheirLines(@ForAll("folded") Folded c) {
    var text = c.text();
    var before = Rope.of(text);
    var e = Decor.placed(before, new Decor.Answer(List.of(), List.of(), c.folds()));
    var afterText = text.substring(0, c.from()) + c.with() + text.substring(c.to());
    var after = Rope.of(afterText);
    var moved = e.moved(after);
    var changed = Lines.changed(before, after);
    var was = Lines.of(before);
    var now = Lines.of(after);
    for (var r : e.folds().all()) {
      if (r.last() < changed.first() || r.header() > changed.lastWas()) {
        var kept =
            moved.folds().all().stream()
                .filter(x ->
                    now.line(x.header()).equals(was.line(r.header()))
                        && now.line(x.last()).equals(was.line(r.last())))
                .findFirst();
        assertThat(kept).as("%s after %s", r, changed).isPresent();
      }
    }
    for (var r : moved.folds().all()) {
      assertThat(r.last()).isLessThan(after.lineCount());
    }
  }

  private static List<Lsp.Token> sorted(List<Lsp.Token> tokens) {
    var out = new ArrayList<>(tokens);
    out.sort(Comparator.comparingInt(Lsp.Token::line).thenComparingInt(Lsp.Token::character));
    return out;
  }
}
