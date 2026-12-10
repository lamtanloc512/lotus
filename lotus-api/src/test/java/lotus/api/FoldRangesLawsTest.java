package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The laws of {@link FoldRanges}: its normal form, its lookups, and how it follows an edit. */
class FoldRangesLawsTest {

  /**
   * An edit that replaced lines {@code from..to} (excluded), moving later lines by {@code shift}.
   */
  record Edit(int from, int to, int shift, int lines) {}

  @Provide
  Arbitrary<List<FoldRanges.Range>> ranges() {
    return Combinators.combine(
            Arbitraries.integers().between(0, 60), Arbitraries.integers().between(1, 25))
        .as((h, n) -> new FoldRanges.Range(h, h + n))
        .list()
        .ofMaxSize(30);
  }

  @Provide
  Arbitrary<Edit> edits() {
    return Combinators.combine(
            Arbitraries.integers().between(0, 90),
            Arbitraries.integers().between(0, 8),
            Arbitraries.integers().between(0, 8))
        .as((from, took, added) -> new Edit(from, from + took, added - took, 100 - took + added));
  }

  private static boolean crossing(FoldRanges.Range a, FoldRanges.Range b) {
    return a.header() < b.header() && b.header() < a.last() && a.last() < b.last();
  }

  @Property
  void ofGivesTheNormalFormWhateverTheOrder(
      @ForAll("ranges") List<FoldRanges.Range> given, @ForAll long seed) {
    var f = FoldRanges.of(given);
    var all = f.all();
    for (int i = 1; i < all.size(); i++) {
      assertThat(all.get(i).header()).isGreaterThan(all.get(i - 1).header());
    }
    for (var a : all) {
      for (var b : all) {
        assertThat(crossing(a, b)).as("%s and %s cross", a, b).isFalse();
      }
    }
    var shuffled = new ArrayList<>(given);
    Collections.shuffle(shuffled, new Random(seed));
    assertThat(FoldRanges.of(shuffled)).isEqualTo(f);
    assertThat(FoldRanges.of(all)).isEqualTo(f);
    assertThat(given.isEmpty() || !f.isEmpty()).isTrue();
  }

  @Property
  void atFindsExactlyTheRangeOfAHeader(
      @ForAll("ranges") List<FoldRanges.Range> given, @ForAll @IntRange(max = 90) int line) {
    var f = FoldRanges.of(given);
    var expected = f.all().stream().filter(r -> r.header() == line).findFirst();
    assertThat(f.at(line)).isEqualTo(expected);
    assertThat(f.heads(line)).isEqualTo(expected.isPresent());
  }

  @Property
  void aroundIsTheInnermostRangeHoldingALine(
      @ForAll("ranges") List<FoldRanges.Range> given, @ForAll @IntRange(max = 90) int line) {
    var f = FoldRanges.of(given);
    Optional<FoldRanges.Range> expected = Optional.empty();
    for (var r : f.all()) {
      if (r.header() <= line && line <= r.last()) {
        expected = Optional.of(r);
      }
    }
    assertThat(f.around(line)).isEqualTo(expected);
  }

  @Property
  void anEditThatReplacesAndMovesNoLineChangesNothing(
      @ForAll("ranges") List<FoldRanges.Range> given, @ForAll @IntRange(max = 90) int line) {
    var f = FoldRanges.of(given);
    assertThat(f.edited(line, line, 0, 100)).isSameAs(f);
  }

  @Property
  void anEditThatAddsNoLineChangesNothing(
      @ForAll("ranges") List<FoldRanges.Range> given, @ForAll @IntRange(max = 30) int at) {
    var f = FoldRanges.of(given);
    var text = new StringBuilder();
    for (int i = 0; i < 100; i++) {
      text.append("line ").append(i).append('\n');
    }
    var before = Rope.of(text);
    int start = before.lineStart(at);
    var after = before.replace(start, start + 3, Rope.of("xyz!"));
    assertThat(f.edited(before, after)).isSameAs(f);
  }

  @Example
  void aLineBrokenBeforeAHeaderMovesItAndOneBrokenAfterItKeepsIt() {
    var f = FoldRanges.of(List.of(new FoldRanges.Range(1, 3)));
    var before = Rope.of("a\nb {\n  c\n}\n");
    var above = before.replace(2, 2, Rope.of("\n"));
    assertThat(f.edited(before, above).all()).containsExactly(new FoldRanges.Range(2, 4));
    var inside = before.replace(5, 5, Rope.of("\n"));
    assertThat(f.edited(before, inside).all()).containsExactly(new FoldRanges.Range(1, 4));
    var gone = before.replace(2, 8, Rope.of(""));
    assertThat(f.edited(before, gone).isEmpty()).isTrue();
  }

  @Property
  void rangesOutsideAnEditStayOrMoveByTheLinesItAdded(
      @ForAll("ranges") List<FoldRanges.Range> given, @ForAll("edits") Edit e) {
    var f = FoldRanges.of(given);
    var after = f.edited(e.from(), e.to(), e.shift(), e.lines());
    int shift = e.shift();
    for (var r : f.all()) {
      if (r.last() < e.from()) {
        assertThat(after.at(r.header())).contains(r);
      } else if (r.header() >= e.to()) {
        assertThat(after.at(r.header() + shift))
            .contains(new FoldRanges.Range(r.header() + shift, r.last() + shift));
      }
    }
    assertThat(FoldRanges.of(after.all())).isEqualTo(after);
    for (var r : after.all()) {
      assertThat(r.last()).isLessThan(e.lines());
    }
  }

  @Example
  void anElseBranchMayStartWhereTheIfEnds() {
    var f =
        FoldRanges.of(
            List.of(
                new FoldRanges.Range(2, 5),
                new FoldRanges.Range(5, 9),
                new FoldRanges.Range(3, 7),
                new FoldRanges.Range(0, 10)));
    assertThat(f.all())
        .containsExactly(
            new FoldRanges.Range(0, 10), new FoldRanges.Range(2, 5), new FoldRanges.Range(5, 9));
    assertThat(f.around(6)).contains(new FoldRanges.Range(5, 9));
    assertThat(f.around(11)).isEmpty();
  }
}
