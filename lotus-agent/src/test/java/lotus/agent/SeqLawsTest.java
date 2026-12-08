package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * {@link Seq} is a list: each operation gives what an ArrayList gives, and leaves its input as is.
 */
class SeqLawsTest {

  /** One step on a list: put a value at a place, add one, or drop some from the end. */
  record Op(int kind, int at, int value) {}

  @Provide
  Arbitrary<List<Op>> ops() {
    var op =
        Combinators.combine(
                Arbitraries.integers().between(0, 9),
                Arbitraries.integers().between(0, 1 << 20),
                Arbitraries.integers())
            .as(Op::new);
    return op.list().ofMaxSize(300);
  }

  @Property(tries = 300)
  void everyStepGivesWhatAnArrayListGives(
      @ForAll @IntRange(min = 0, max = 3000) int start, @ForAll("ops") List<Op> ops) {
    var model = new ArrayList<Integer>();
    Seq<Integer> seq = Seq.empty();
    for (int i = 0; i < start; i++) {
      model.add(i);
      seq = seq.plus(i);
    }
    assertThat(seq).isEqualTo(model);
    for (var op : ops) {
      var before = seq;
      var kept = List.copyOf(model);
      switch (op.kind()) {
        case 0, 1, 2, 3, 4 -> {
          model.add(op.value());
          seq = seq.plus(op.value());
        }
        case 5, 6, 7 -> {
          if (!model.isEmpty()) {
            int at = op.at() % model.size();
            model.set(at, op.value());
            seq = seq.with(at, op.value());
          }
        }
        default -> {
          int n = model.isEmpty() ? 0 : op.at() % Math.min(model.size() + 1, 70);
          for (int i = 0; i < n; i++) {
            model.removeLast();
          }
          seq = seq.dropLast(n);
        }
      }
      assertThat(seq).hasSize(model.size()).isEqualTo(model);
      assertThat(before).as("the list it was made from").isEqualTo(kept);
    }
  }

  @Property(tries = 50)
  void copyOfGivesTheSameElementsAndKeepsASeqAsItIs(
      @ForAll @IntRange(min = 0, max = 2500) int size) {
    var list = new ArrayList<Integer>();
    for (int i = 0; i < size; i++) {
      list.add(i * 7);
    }
    var seq = Seq.copyOf(list);
    assertThat(seq).isEqualTo(list);
    assertThat(Seq.copyOf(seq)).isSameAs(seq);
  }

  @Example
  void itHoldsNoNullAndNoPlaceOutsideIt() {
    Seq<String> seq = Seq.<String>empty().plus("a");
    assertThatThrownBy(() -> seq.plus(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> seq.with(0, null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> seq.get(1)).isInstanceOf(IndexOutOfBoundsException.class);
    assertThatThrownBy(() -> seq.with(-1, "b")).isInstanceOf(IndexOutOfBoundsException.class);
    assertThatThrownBy(() -> Seq.copyOf(Arrays.asList("a", null)))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> seq.add("b")).isInstanceOf(UnsupportedOperationException.class);
  }
}
