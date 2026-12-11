package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Key;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;

/**
 * What a lazy column remembers of its rows ({@link LazyRows}), ADR 0126, through any run of changes
 * to its list (rows replaced, appended, removed) and of rows measured. Laws: the top of a row is
 * the heights above it, measured or the estimate, and a gap after each; the row found at an offset
 * is the one whose top and gap lie above it; a key's place is the place of its item in the list
 * now; and the widest row is the widest of the natural widths measured at the width offered.
 */
class LazyRowsLawsTest {

  private static final Ui<String> UI = Ui.of();

  /** One step: the list changed, or some rows measured, or the column offered another width. */
  sealed interface Op {}

  record Replace(int at, int version) implements Op {}

  record Append(int count) implements Op {}

  record Drop(int count) implements Op {}

  record Measure(int at, float height, float width) implements Op {}

  record Offer(float width) implements Op {}

  private static Node.Split<String> split(List<String> items) {
    return UI.split(items, x -> x, "", x -> false, (x, c) -> UI.text(x));
  }

  @Property(tries = 300)
  void theMemoAnswersAsTheListAndItsMeasuresDo(
      @ForAll("ops") List<Op> ops, @ForAll("gaps") float gap) {
    var rows = new LazyRows<String>();
    var items = new ArrayList<String>();
    var heights = new HashMap<Integer, Float>();
    var widths = new HashMap<Integer, Float>();
    int next = 0;
    rows.sync(split(List.copyOf(items)), gap);
    rows.offered(100);
    for (var op : ops) {
      switch (op) {
        case Replace(int at, int version) when !items.isEmpty() -> {
          int j = Math.floorMod(at, items.size());
          items.set(j, "item-" + next++ + "-v" + version);
          widths.remove(j);
          rows.sync(split(List.copyOf(items)), gap);
        }
        case Replace _ -> {}
        case Append(int count) -> {
          for (int i = 0; i < count; i++) {
            items.add("item-" + next++);
          }
          rows.sync(split(List.copyOf(items)), gap);
        }
        case Drop(int count) -> {
          for (int i = 0; i < count && !items.isEmpty(); i++) {
            heights.remove(items.size() - 1);
            widths.remove(items.size() - 1);
            items.removeLast();
          }
          rows.sync(split(List.copyOf(items)), gap);
        }
        case Measure(int at, float height, float width) when !items.isEmpty() -> {
          int j = Math.floorMod(at, items.size());
          rows.measured(j, height);
          rows.natural(j, width);
          heights.put(j, height);
          widths.put(j, width);
        }
        case Measure _ -> {}
        case Offer(float width) -> {
          if (rows.offered() != width) {
            widths.clear();
          }
          rows.offered(width);
        }
      }
    }
    int n = items.size();
    assertThat(rows.size()).isEqualTo(n);
    double top = 0;
    for (int i = 0; i < n; i++) {
      assertThat(rows.top(i)).as("the top of row %d", i).isCloseTo(top, offset(0.01));
      if (heights.containsKey(i)) {
        assertThat(rows.known(i)).isTrue();
        assertThat(rows.height(i)).isEqualTo(heights.get(i));
      }
      float h = rows.height(i);
      if (h + gap > 0.1f) {
        assertThat(rows.rowAt(top + 0.05)).as("the row at the top of row %d", i).isEqualTo(i);
      }
      top += h + gap;
    }
    for (int i = 0; i < n; i++) {
      assertThat(rows.indexOf(Key.of(items.get(i)), split(List.copyOf(items))))
          .as("the place of %s", items.get(i))
          .isEqualTo(i);
    }
    assertThat(rows.indexOf(Key.of("missing"), split(List.copyOf(items)))).isEqualTo(-1);
    float widest = 0;
    for (var w : widths.values()) {
      widest = Math.max(widest, w);
    }
    assertThat(rows.widest()).isEqualTo(widest);
  }

  @Property(tries = 100)
  void aKeyAskedBeforeTheListChangedIsFoundWhereItIsNow(
      @ForAll("ops") List<Op> ops, @ForAll("gaps") float gap) {
    var rows = new LazyRows<String>();
    var items = new ArrayList<String>();
    for (int i = 0; i < 20; i++) {
      items.add("item-" + i);
    }
    rows.sync(split(List.copyOf(items)), gap);
    assertThat(rows.indexOf(Key.of("item-3"), split(List.copyOf(items)))).isEqualTo(3);
    int next = 20;
    Map<String, Integer> where = new HashMap<>();
    for (var op : ops) {
      switch (op) {
        case Replace(int at, int version) when !items.isEmpty() ->
            items.set(Math.floorMod(at, items.size()), "item-" + next++ + "-v" + version);
        case Append(int count) -> {
          for (int i = 0; i < count; i++) {
            items.add("item-" + next++);
          }
        }
        case Drop(int count) -> {
          for (int i = 0; i < count && !items.isEmpty(); i++) {
            items.removeLast();
          }
        }
        default -> {}
      }
      rows.sync(split(List.copyOf(items)), gap);
    }
    for (int i = 0; i < items.size(); i++) {
      where.put(items.get(i), i);
    }
    for (var e : where.entrySet()) {
      assertThat(rows.indexOf(Key.of(e.getKey()), split(List.copyOf(items))))
          .isEqualTo(e.getValue());
    }
  }

  @Provide
  Arbitrary<List<Op>> ops() {
    Arbitrary<Op> replace =
        Combinators.combine(Arbitraries.integers(), Arbitraries.integers().between(0, 9))
            .as(Replace::new);
    Arbitrary<Op> append = Arbitraries.integers().between(0, 40).map(Append::new);
    Arbitrary<Op> drop = Arbitraries.integers().between(0, 10).map(Drop::new);
    Arbitrary<Op> measure =
        Combinators.combine(
                Arbitraries.integers(),
                Arbitraries.floats().between(0, 300),
                Arbitraries.floats().between(0, 500))
            .as(Measure::new);
    Arbitrary<Op> offer = Arbitraries.of(100f, 100f, 100f, 240f).map(Offer::new);
    return Arbitraries.frequencyOf(
            Tuple.of(2, replace),
            Tuple.of(3, append),
            Tuple.of(1, drop),
            Tuple.of(5, measure),
            Tuple.of(1, offer))
        .list()
        .ofMaxSize(80);
  }

  @Provide
  Arbitrary<Float> gaps() {
    return Arbitraries.of(0f, 4f, 12f);
  }
}
