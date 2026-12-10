package lotus.syntax;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link Painter}: well-formed spans, the smallest capture wins, windows agree. */
class PainterLawsTest {

  private static final List<String> SCOPES =
      List.of("keyword.control", "string.quoted", "comment.line", Painter.NONE);

  /** Ten lines of ten characters each, with a line break between: starts at 0, 11, 22... */
  private static final int LINES = 10;

  private static int[] starts(int first, int last) {
    var out = new int[last - first + 1];
    for (int l = first; l <= last; l++) {
      out[l - first] = l * 11;
    }
    return out;
  }

  private static int[] ends(int first, int last) {
    var out = starts(first, last);
    for (int i = 0; i < out.length; i++) {
      out[i] += 10;
    }
    return out;
  }

  @Provide
  Arbitrary<List<Painter.Capture>> captures() {
    return Combinators.combine(
            Arbitraries.integers().between(0, LINES * 11),
            Arbitraries.integers().between(1, 40),
            Arbitraries.integers().between(0, 5),
            Arbitraries.of(SCOPES))
        .as((s, n, p, scope) -> new Painter.Capture(s, s + n, p, scope))
        .list()
        .ofMaxSize(12);
  }

  @Property
  void spansLieInsideTheirLineSortedApartAndNotEmpty(
      @ForAll("captures") List<Painter.Capture> captures) {
    var lines = Painter.paint(starts(0, LINES - 1), ends(0, LINES - 1), captures);
    assertThat(lines).hasSize(LINES);
    for (var spans : lines) {
      for (int i = 0; i < spans.size(); i++) {
        var s = spans.get(i);
        assertThat(s.start()).isLessThan(s.end());
        assertThat(s.end()).isLessThanOrEqualTo(10);
        assertThat(s.scope()).isNotEqualTo(Painter.NONE);
        if (i > 0) {
          var before = spans.get(i - 1);
          assertThat(s.start()).isGreaterThanOrEqualTo(before.end());
          if (s.start() == before.end()) {
            assertThat(s.scope()).isNotEqualTo(before.scope());
          }
        }
      }
    }
  }

  @Property
  void aCharacterTakesTheScopeOfTheSmallestCaptureOverItTheLaterPatternAmongEquals(
      @ForAll("captures") List<Painter.Capture> captures) {
    var lines = Painter.paint(starts(0, LINES - 1), ends(0, LINES - 1), captures);
    for (int l = 0; l < LINES; l++) {
      for (int c = 0; c < 10; c++) {
        int at = l * 11 + c;
        Painter.Capture best = null;
        for (var x : captures) {
          if (x.start() <= at && at < x.end()) {
            int size = x.end() - x.start();
            int bestSize = best == null ? Integer.MAX_VALUE : best.end() - best.start();
            if (size < bestSize || size == bestSize && x.pattern() >= best.pattern()) {
              best = x;
            }
          }
        }
        String want = best == null || best.scope().equals(Painter.NONE) ? null : best.scope();
        String got = null;
        for (var s : lines.get(l)) {
          if (s.start() <= c && c < s.end()) {
            got = s.scope();
          }
        }
        assertThat(got).as("line %d column %d", l, c).isEqualTo(want);
      }
    }
  }

  @Property
  void aLineComesOutTheSameInAnyWindowThatHoldsIt(
      @ForAll("captures") List<Painter.Capture> captures,
      @ForAll("lines") int first,
      @ForAll("lines") int size) {
    int last = Math.min(LINES - 1, first + size);
    var window = Painter.paint(starts(first, last), ends(first, last), captures);
    var each = new ArrayList<List<SyntaxTree.Span>>();
    for (int l = first; l <= last; l++) {
      each.add(Painter.paint(starts(l, l), ends(l, l), captures).getFirst());
    }
    assertThat(window).isEqualTo(each);
  }

  @Provide
  Arbitrary<Integer> lines() {
    return Arbitraries.integers().between(0, LINES - 1);
  }
}
