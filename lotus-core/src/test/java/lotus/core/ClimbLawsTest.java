package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Rope;
import lotus.api.SelectionRanges;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The laws of {@link Climb}: Expand Selection holds, Shrink Selection gives back. */
class ClimbLawsTest {

  /**
   * A text, its selections, and what a server might answer: any ranges, sensible or not.
   *
   * @param text the text
   * @param selections the selections
   * @param given for each selection, the ranges the answer gives
   */
  record Case(Rope text, Selections selections, List<List<TextRange>> given) {}

  private static final List<String> PIECES =
      List.of("foo", " ", "\n", "\n  ", "(", ")", "{", "}", "\"", ",", "bar(x)", "😀");

  @Provide
  Arbitrary<Case> cases() {
    var text =
        Arbitraries.of(PIECES).list().ofMinSize(1).ofMaxSize(30).map(p -> String.join("", p));
    return text.flatMap(t -> {
      var stops = new ArrayList<Integer>();
      for (int i = 0; i <= t.length(); i++) {
        if (i == t.length() || !Character.isLowSurrogate(t.charAt(i))) {
          stops.add(i);
        }
      }
      var at = Arbitraries.of(stops);
      var range = Combinators.combine(at, at).as(Selections.Range::new);
      var span =
          Combinators.combine(Arbitraries.integers().between(0, t.length() + 3), at)
              .as((a, b) -> new TextRange(Math.min(a, b), Math.max(a, b)));
      return Combinators.combine(
              range.list().ofMinSize(1).ofMaxSize(3), span.list().ofMaxSize(5).list().ofSize(3))
          .as((ranges, given) ->
              new Case(Rope.of(t), Selections.of(ranges, ranges.size() - 1), given));
    });
  }

  private static SelectionRanges answer(SelectionRanges.Ask ask, List<List<TextRange>> given) {
    return new SelectionRanges(ask, given.subList(0, Math.min(given.size(), ask.at().size())));
  }

  /** Expand {@code times} times, answering the first question with {@code c.given()}. */
  private static List<Selections> expand(Case c, int times, boolean asks) {
    var out = new ArrayList<Selections>();
    var now = c.selections();
    out.add(now);
    Climb.State state = Climb.IDLE;
    for (int i = 0; i < times; i++) {
      var step = Climb.expand(state, c.text(), now, asks, 0);
      if (step.ask().isPresent()) {
        step = Climb.answered(step.state(), c.text(), now, answer(step.ask().get(), c.given()));
      }
      state = step.state();
      now = step.select().orElse(now);
      out.add(now);
      if (state instanceof Climb.Idle) {
        break;
      }
    }
    return out;
  }

  private static boolean holds(Selections outer, Selections inner) {
    for (var r : inner.ranges()) {
      boolean in = false;
      for (var o : outer.ranges()) {
        in |= o.start() <= r.start() && r.end() <= o.end();
      }
      if (!in) {
        return false;
      }
    }
    return true;
  }

  @Property
  void everySelectionAfterAnExpandHoldsTheOneBefore(
      @ForAll("cases") Case c,
      @ForAll @IntRange(min = 1, max = 8) int times,
      @ForAll boolean asks) {
    var seen = expand(c, times, asks);
    for (int i = 1; i < seen.size(); i++) {
      assertThat(holds(seen.get(i), seen.get(i - 1))).as("step %d", i).isTrue();
      for (var r : seen.get(i).ranges()) {
        assertThat(r.end()).isLessThanOrEqualTo(c.text().length());
      }
    }
  }

  @Property
  void shrinkingAsOftenAsExpandingGivesBackWhereItStarted(
      @ForAll("cases") Case c,
      @ForAll @IntRange(min = 1, max = 8) int times,
      @ForAll boolean asks) {
    var now = c.selections();
    Climb.State state = Climb.IDLE;
    var path = new ArrayList<Selections>();
    path.add(now);
    for (int i = 0; i < times; i++) {
      var step = Climb.expand(state, c.text(), now, asks, 0);
      if (step.ask().isPresent()) {
        step = Climb.answered(step.state(), c.text(), now, answer(step.ask().get(), c.given()));
      }
      state = step.state();
      now = step.select().orElse(now);
      Assume.that(state instanceof Climb.Climbing); // selections that met are one: no way back
      if (!now.equals(path.getLast())) {
        path.add(now);
      }
    }
    for (int i = path.size() - 2; i >= 0; i--) {
      var step = Climb.shrink(state, c.text(), now);
      state = step.state();
      now = step.select().orElse(now);
      assertThat(now).isEqualTo(path.get(i));
    }
    assertThat(now).isEqualTo(c.selections());
    assertThat(Climb.shrink(state, c.text(), now).select()).isEmpty();
  }

  @Property
  void anAnswerToAnotherQuestionOrAfterAMoveChangesNothing(@ForAll("cases") Case c) {
    var step = Climb.expand(Climb.IDLE, c.text(), c.selections(), true, 0);
    var ask = step.ask().orElseThrow();
    var other = new SelectionRanges.Ask(c.text(), List.of(-1));
    var ignored = Climb.answered(step.state(), c.text(), c.selections(), answer(other, c.given()));
    assertThat(ignored.select()).isEmpty();
    assertThat(ignored.state()).isEqualTo(step.state());
    var moved = Selections.single(0, 0);
    Assume.that(!moved.equals(c.selections()));
    var late = Climb.answered(step.state(), c.text(), moved, answer(ask, c.given()));
    assertThat(late.select()).isEmpty();
  }

  @Example
  void anExpandAsksOnceAndWaitsThenGrowsByItselfOnceTheWaitIsOver() {
    var text = Rope.of("foo bar");
    var at = Selections.single(5, 5);
    var asked = Climb.expand(Climb.IDLE, text, at, true, 10);
    assertThat(asked.ask()).contains(new SelectionRanges.Ask(text, List.of(5)));
    var again = Climb.expand(asked.state(), text, at, true, 10.5);
    assertThat(again.ask()).isEmpty();
    assertThat(again.select()).isEmpty();
    var late = Climb.expand(asked.state(), text, at, true, 10 + Climb.WAIT);
    assertThat(late.ask()).isEmpty();
    assertThat(late.select()).contains(Selections.single(4, 7));
  }

  @Example
  void anAnswersRangesAreClimbedWithoutAskingAgainThenTheRulesTakeOver() {
    var text = Rope.of("a(bc, de)\n");
    var at = Selections.single(3, 3);
    var asked = Climb.expand(Climb.IDLE, text, at, true, 0);
    var ranges =
        new SelectionRanges(
            asked.ask().orElseThrow(),
            List.of(List.of(new TextRange(2, 4), new TextRange(1, 9), new TextRange(0, 9))));
    var one = Climb.answered(asked.state(), text, at, ranges);
    assertThat(one.select()).contains(Selections.single(2, 4));
    var two = Climb.expand(one.state(), text, one.select().get(), true, 0);
    assertThat(two.ask()).isEmpty();
    assertThat(two.select()).contains(Selections.single(1, 9));
    var three = Climb.expand(two.state(), text, two.select().get(), true, 0);
    var four = Climb.expand(three.state(), text, three.select().get(), true, 0);
    assertThat(three.select()).contains(Selections.single(0, 9));
    assertThat(four.select()).contains(Selections.single(0, 10));
    var back = Climb.shrink(four.state(), text, four.select().get());
    assertThat(back.select()).contains(Selections.single(0, 9));
    assertThat(Climb.shrink(back.state(), text, Selections.single(0, 1)).select())
        .as("a selection the user changed")
        .isEqualTo(Optional.empty());
  }
}
