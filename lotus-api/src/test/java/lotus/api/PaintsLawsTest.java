package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of {@link Paints}: sorted, not overlapping, not empty; {@code between} finds what
 * reaches in.
 */
class PaintsLawsTest {

  @Provide
  Arbitrary<List<Paints.Paint>> ranges() {
    var paint =
        Combinators.combine(
                Arbitraries.integers().between(0, 60),
                Arbitraries.integers().between(0, 8),
                Arbitraries.of(Color.rgb(1, 2, 3), Color.rgb(4, 5, 6)))
            .as((s, n, c) -> new Paints.Paint(s, s + n, Style.empty().color(c)));
    return paint.list().ofMaxSize(20);
  }

  @Property
  void thePaintsAreSortedNotOverlappingAndNotEmpty(@ForAll("ranges") List<Paints.Paint> ranges) {
    var paints = Paints.of(ranges);
    int reached = 0;
    for (int i = 0; i < paints.size(); i++) {
      var p = paints.get(i);
      assertThat(p.end()).isGreaterThan(p.start());
      assertThat(p.start()).isGreaterThanOrEqualTo(reached);
      reached = p.end();
    }
  }

  @Property
  void everyPaintedIndexWasInARange(@ForAll("ranges") List<Paints.Paint> ranges) {
    var paints = Paints.of(ranges);
    for (int i = 0; i < paints.size(); i++) {
      var p = paints.get(i);
      for (int k = p.start(); k < p.end(); k++) {
        int index = k;
        assertThat(ranges)
            .anyMatch(r -> r.start() <= index && index < r.end() && r.style().equals(p.style()));
      }
    }
    for (var r : ranges) { // and every index a range covers is painted
      for (int k = r.start(); k < r.end(); k++) {
        assertThat(paints.between(k, k + 1)).hasSize(1);
      }
    }
  }

  @Property
  void betweenGivesThePaintsThatReachIn(
      @ForAll("ranges") List<Paints.Paint> ranges, @ForAll("bounds") int[] range) {
    var paints = Paints.of(ranges);
    int from = Math.min(range[0], range[1]);
    int to = Math.max(range[0], range[1]);
    var expected = new ArrayList<Paints.Paint>();
    for (int i = 0; i < paints.size(); i++) {
      var p = paints.get(i);
      if (from < to && p.start() < to && p.end() > from) {
        expected.add(p);
      }
    }
    assertThat(paints.between(from, to)).isEqualTo(expected);
  }

  @Property
  void movedEqualsThePaintsMovedOneByOne(
      @ForAll("ranges") List<Paints.Paint> ranges,
      @ForAll("bounds") int[] range,
      @ForAll @net.jqwik.api.constraints.IntRange(min = 0, max = 12) int typed) {
    var paints = Paints.of(ranges);
    int from = Math.min(range[0], range[1]);
    int to = Math.max(range[0], range[1]);
    int shift = typed - (to - from);
    var expected = new ArrayList<Paints.Paint>();
    for (int i = 0; i < paints.size(); i++) {
      var p = paints.get(i);
      if (p.end() < from) {
        expected.add(p);
      } else if (p.start() > to) {
        expected.add(new Paints.Paint(p.start() + shift, p.end() + shift, p.style()));
      }
    }
    assertThat(paints.moved(from, to, shift)).isEqualTo(Paints.of(expected));
  }

  @Provide
  Arbitrary<int[]> bounds() {
    return Arbitraries.integers().between(0, 70).array(int[].class).ofSize(2);
  }
}
