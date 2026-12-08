package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * A row that wraps flows its children onto lines. Monospace text: 7 x 17.5 per character at the
 * default 14 px.
 */
class LayoutWrapTest {

  private final Ui<String> ui = Ui.of();

  private LayoutBox<String> place(Node<String> node, float w, float h) {
    return Layout.measure(node, Size.of(w, h), Trees.TEXT).root();
  }

  @Example
  void childrenThatDoNotFitGoToTheNextLine() {
    // "aaa" "bbb" "ccc" are 21 px each, the gap is 5: two fit in 50 px (47), the third wraps
    var root =
        place(
            ui.column(ui.row(ui.text("aaa"), ui.text("bbb"), ui.text("ccc")).gap(5).wraps()),
            50,
            200);
    var row = root.children().getFirst();
    assertThat(row.children().get(0).bounds()).isEqualTo(new Rect(0, 0, 21, 17.5f));
    assertThat(row.children().get(1).bounds()).isEqualTo(new Rect(26, 0, 21, 17.5f));
    assertThat(row.children().get(2).bounds()).isEqualTo(new Rect(0, 22.5f, 21, 17.5f));
    assertThat(row.bounds().height()).isEqualTo(40f);
  }

  @Example
  void aRowThatFitsStaysOnOneLine() {
    var root = place(ui.column(ui.row(ui.text("aaa"), ui.text("bbb")).gap(5).wraps()), 200, 200);
    var row = root.children().getFirst();
    assertThat(row.children().get(1).bounds()).isEqualTo(new Rect(26, 0, 21, 17.5f));
    assertThat(row.bounds().height()).isEqualTo(17.5f);
  }

  @Example
  void aChildWiderThanTheRowSitsAloneOnItsLineAtTheRowsWidth() {
    var root =
        place(
            ui.column(ui.row(ui.text("a"), ui.text("bbbbbbbbbbbb"), ui.text("c")).wraps()),
            50,
            200);
    var row = root.children().getFirst();
    assertThat(row.children().get(1).bounds().x()).isEqualTo(0f);
    assertThat(row.children().get(1).bounds().width()).isEqualTo(50f);
    assertThat(row.children().get(2).bounds().y())
        .isGreaterThan(row.children().get(1).bounds().y());
  }

  @Example
  void aWrappingRowNeedsOnlyAsMuchWidthAsItsWidestChild() {
    assertThat(Layout.minWidth(ui.row(ui.text("aaa"), ui.text("bbbbb")).gap(5).wraps(), Trees.TEXT))
        .isEqualTo(35f);
  }

  @Example
  void aMaxHeightCutsATallColumnAndLeavesAShortOneAlone() {
    var tall = ui.column(ui.text("a"), ui.text("b"), ui.text("c")).maxHeight(30).scrollY();
    var short_ = ui.column(ui.text("a")).maxHeight(30).scrollY();
    var root = place(ui.column(tall, short_).align(Align.START), 100, 200);
    assertThat(root.children().get(0).bounds().height()).isEqualTo(30f);
    assertThat(root.children().get(1).bounds().height()).isEqualTo(17.5f);
    assertThat(Scrolling.maxOffset(root.children().get(0))).isEqualTo(22.5f);
    assertThat(Scrolling.maxOffset(root.children().get(1))).isEqualTo(0f);
  }

  @Property
  void noChildPassesTheRowsEdgeAndNeighboursAreTheGapApart(
      @ForAll("words") List<String> words, @ForAll("widths") int width, @ForAll("gaps") int gap) {
    var texts = new ArrayList<Node.Keyed<String>>();
    words.forEach(w -> texts.add(ui.text(w).noWrap().key(texts.size())));
    var row = place(ui.column(ui.row(texts).gap(gap).wraps()), width, 2000).children().getFirst();
    float edge = row.bounds().x() + row.bounds().width();
    for (var child : row.children()) {
      var b = child.bounds();
      assertThat(b.x() + b.width()).isLessThanOrEqualTo(Math.max(edge, b.width()) + 0.01f);
      assertThat(b.x()).isGreaterThanOrEqualTo(0f);
    }
    for (int i = 1; i < row.children().size(); i++) {
      var a = row.children().get(i - 1).bounds();
      var b = row.children().get(i).bounds();
      boolean sameLine = b.y() == a.y();
      boolean apart =
          sameLine
              ? b.x() >= a.x() + a.width() + gap - 0.01f
              : b.y() >= a.y() + a.height() + gap - 0.01f;
      assertThat(apart).isTrue();
    }
    if (!row.children().isEmpty()) {
      var last = row.children().getLast().bounds();
      assertThat(row.bounds().y() + row.bounds().height())
          .isCloseTo(last.y() + last.height(), within(0.01f));
    }
  }

  @Provide
  Arbitrary<Integer> gaps() {
    return Arbitraries.integers().between(0, 12);
  }

  @Provide
  Arbitrary<List<String>> words() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(9)
        .list()
        .ofMaxSize(30);
  }

  @Provide
  Arbitrary<Integer> widths() {
    return Arbitraries.integers().between(20, 400);
  }
}
