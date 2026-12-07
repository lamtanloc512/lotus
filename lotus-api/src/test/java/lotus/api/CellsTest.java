package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A grid's cells: a row of runs reads back as its text, and nothing leaves the grid. */
class CellsTest {

  private static final Cells.Look LOOK = Cells.Look.of(Color.rgb(0, 0, 0));

  @Provide
  Arbitrary<List<String>> words() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(6)
        .list()
        .ofMaxSize(6);
  }

  /**
   * Law: runs placed with gaps read back as the words with those gaps, and the end of the row has
   * no spaces.
   */
  @Property
  void aRowReadsBackAsItsRunsWithTheirGaps(
      @ForAll("words") List<String> words, @ForAll("gaps") List<Integer> gaps) {
    var runs = new ArrayList<Cells.Run>();
    var expected = new StringBuilder();
    int at = 0;
    for (int i = 0; i < words.size(); i++) {
      int gap = gaps.get(i % gaps.size());
      at += gap;
      expected.repeat(' ', gap).append(words.get(i));
      runs.add(new Cells.Run(at, words.get(i), words.get(i).length(), LOOK));
      at += words.get(i).length();
    }
    var cells = new Cells(Math.max(at, 1), 1, List.of(new Cells.Line(runs)), Optional.empty());
    assertThat(cells.text(0)).isEqualTo(expected.toString().stripTrailing());
    assertThat(cells.text(0)).doesNotEndWith(" ");
  }

  @Provide
  Arbitrary<List<Integer>> gaps() {
    return Arbitraries.integers().between(0, 3).list().ofMinSize(1).ofMaxSize(4);
  }

  @Example
  void nothingLeavesTheGrid() {
    var run = new Cells.Run(78, "abc", 3, LOOK);
    assertThatThrownBy(
            () -> new Cells(80, 24, List.of(new Cells.Line(List.of(run))), Optional.empty()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("81");
    assertThatThrownBy(() ->
            new Cells.Line(
                List.of(new Cells.Run(0, "ab", 2, LOOK), new Cells.Run(1, "c", 1, LOOK))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("overlaps");
    assertThatThrownBy(() ->
            new Cells(
                2,
                2,
                List.of(),
                Optional.of(new Cells.Cursor(2, 0, Cells.Cursor.Shape.BLOCK, Color.rgb(0, 0, 0)))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("outside");
    assertThat(Cells.blank(80, 24).text(5)).isEmpty();
  }

  @Example
  void aGridWithHandlersTakesFocusAndOneWithoutDoesNot() {
    Ui<String> ui = Ui.of();
    assertThat(ui.grid(Cells.blank(4, 2)).on().focusable()).isFalse();
    assertThat(ui.grid(Cells.blank(4, 2)).onText(t -> t).on().focusable()).isTrue();
    assertThat(ui.grid(Cells.blank(4, 2)).onKey(k -> Optional.of(k.toString())).on().focusable())
        .isTrue();
    assertThat(ui.grid(Cells.blank(4, 2)).onMouse(m -> Optional.of("m")).on().focusable()).isTrue();
  }
}
