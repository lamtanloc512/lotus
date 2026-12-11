package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.FoldRanges;
import lotus.api.Rope;
import lotus.api.SelectionRanges;
import lotus.api.TextRange;
import lotus.core.Lines;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A server's folding ranges placed in a text and carried through edits ({@link Structure}). Laws: a
 * folding range wholly before or after an edit heads and ends on the same lines of text as before;
 * carried ranges stay inside the text; a text that did not change keeps them and their freshness;
 * ranges past the last line are cut to it and those that hide nothing are left out; a selection
 * answer has one chain per place, in the asked text's indices.
 */
class StructureLawsTest {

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
    var e = Structure.placed(before, c.folds());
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

  @Property(tries = 100)
  void aTextThatDidNotChangeKeepsItsRangesAndFreshness(@ForAll("folded") Folded c) {
    var e = Structure.placed(Rope.of(c.text()), c.folds());
    var same = e.moved(Rope.of(c.text()));
    assertThat(same.fresh()).isTrue();
    assertThat(same.folds()).isEqualTo(e.folds());
    assertThat(e.moved(e.text())).isSameAs(e);
  }

  @Example
  void rangesPastTheLastLineAreCutAndThoseThatHideNothingLeftOut() {
    var text = Rope.of("a\nb\nc");
    var folds =
        Structure.folds(
            text, List.of(new Lsp.Folding(0, 9), new Lsp.Folding(2, 2), new Lsp.Folding(-1, 1)));
    assertThat(folds.all()).containsExactly(new FoldRanges.Range(0, 2));
  }

  @Example
  void aSelectionAnswerHasOneChainPerPlaceInTheTextsIndices() {
    var text = Rope.of("ab\ncd(ef)\n");
    var ask = new SelectionRanges.Ask(text, List.of(7, 0));
    assertThat(Structure.positions(ask)).containsExactly(new Lsp.Pos(1, 4), new Lsp.Pos(0, 0));
    var inner = new Lsp.Span(new Lsp.Pos(1, 3), new Lsp.Pos(1, 5));
    var line = new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 6));
    var answer = Structure.ranges(ask, List.of(List.of(inner, line)));
    assertThat(answer.chains())
        .containsExactly(List.of(new TextRange(6, 8), new TextRange(3, 9)), List.of());
  }
}
