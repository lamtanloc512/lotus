package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import lotus.api.Align;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.Example;
import org.assertj.core.api.Assertions;

/** Small hand-computed layouts. Monospace text: 7 x 17.5 per character at the default 14 px. */
class LayoutExamplesTest {

  private final Ui<String> ui = Ui.of();

  private LayoutBox<String> place(Node<String> node, float w, float h) {
    return Layout.measure(node, Size.of(w, h), Trees.TEXT).root();
  }

  @Example
  void aSpacerPushesTheLastItemToTheEnd() {
    var root = place(ui.row(ui.text("a"), ui.spacer(), ui.text("b")), 100, 20);
    assertThat(root.children().get(2).bounds()).isEqualTo(new Rect(93, 0, 7, 20));
    assertThat(root.children().get(1).bounds()).isEqualTo(new Rect(7, 0, 86, 20));
  }

  @Example
  void spacersShareByGrow() {
    var root = place(ui.row(ui.spacer(1), ui.spacer(3)), 100, 10);
    assertThat(root.children().get(0).bounds().width()).isEqualTo(25f);
    assertThat(root.children().get(1).bounds().width()).isEqualTo(75f);
  }

  @Example
  void crossAxisAlignment() {
    assertThat(
            place(ui.column(ui.text("ab")).align(Align.START), 100, 50)
                .children()
                .getFirst()
                .bounds())
        .isEqualTo(new Rect(0, 0, 14, 17.5f));
    assertThat(
            place(ui.column(ui.text("ab")).align(Align.CENTER), 100, 50)
                .children()
                .getFirst()
                .bounds())
        .isEqualTo(new Rect(43, 0, 14, 17.5f));
    assertThat(
            place(ui.column(ui.text("ab")).align(Align.END), 100, 50)
                .children()
                .getFirst()
                .bounds())
        .isEqualTo(new Rect(86, 0, 14, 17.5f));
    assertThat(place(ui.column(ui.text("ab")), 100, 50).children().getFirst().bounds())
        .isEqualTo(new Rect(0, 0, 100, 17.5f));
  }

  @Example
  void unbreakableContentOverflowsInsteadOfShrinkingBelowItsLongestWord() {
    var root = place(ui.row(ui.text("abcdefghij"), ui.text("k")), 50, 20);
    assertThat(root.children().get(0).bounds().width()).isEqualTo(70f);
    assertThat(root.children().get(1).bounds().x()).isEqualTo(70f);
  }

  @Example
  void aRowShrinksItsTextSoItWraps() {
    // "hello world again" is 119 px; the row is 80 px; its longest word is 35 px, so it shrinks and
    // wraps
    var root = place(ui.row(ui.text("hello world again")).align(Align.START), 80, 200);
    assertThat(root.children().getFirst().bounds()).isEqualTo(new Rect(0, 0, 80, 35));
  }

  @Example
  void aNoWrapTextKeepsItsWholeLineWhileItsSiblingShrinks() {
    // like a button beside a long description: "Sign in" (49 px) stays one line, the other text
    // takes the rest
    var root =
        place(
            ui.row(ui.text("hello world again and again").grow(1), ui.text("Sign in").noWrap())
                .align(Align.START),
            120,
            200);
    var label = root.children().get(1).bounds();
    assertThat(label.width()).isEqualTo(49f);
    assertThat(root.children().get(0).bounds().width()).isEqualTo(120f - 49f);
  }

  @Example
  void siblingsShrinkInProportionToTheirNaturalWidths() {
    // naturals 119 and 77: 196 in 91 px, both shrink by the same ratio and stay above their longest
    // words
    var root =
        place(
            ui.row(ui.text("hello world again"), ui.text("aaa bbb ccc")).align(Align.START),
            91,
            200);
    float a = root.children().get(0).bounds().width();
    float b = root.children().get(1).bounds().width();
    assertThat(a + b).isEqualTo(91f);
    assertThat(a / b).isCloseTo(119f / 77f, Assertions.within(0.01f));
  }

  @Example
  void aChildStoppedAtItsMinimumLeavesTheRestToTheOthers() {
    // "aaaaaaaaaa" cannot go below 70; the other text takes all the shrinking
    var root =
        place(
            ui.row(ui.text("aaaaaaaaaa"), ui.text("hello world again")).align(Align.START),
            120,
            200);
    assertThat(root.children().get(0).bounds().width()).isEqualTo(70f);
    assertThat(root.children().get(1).bounds().width()).isEqualTo(50f);
  }

  @Example
  void fixedWidthsNeverShrink() {
    var root =
        place(
            ui.row(ui.row().width(60), ui.text("hello world again")).align(Align.START), 100, 200);
    assertThat(root.children().get(0).bounds().width()).isEqualTo(60f);
    assertThat(root.children().get(1).bounds().width()).isEqualTo(40f);
  }

  @Example
  void paddingLargerThanTheBoxLeavesAnEmptyContentArea() {
    var root = place(ui.column(ui.spacer()).padding(30), 40, 40);
    assertThat(root.children().getFirst().bounds()).isEqualTo(new Rect(30, 30, 0, 0));
  }

  @Example
  void aFixedSidebarAndAGrowingMainPanel() {
    var root =
        place(
            ui.row(ui.column(ui.text("nav")).width(260), ui.column(ui.text("main")).grow(1)),
            1000,
            600);
    assertThat(root.children().get(0).bounds()).isEqualTo(new Rect(0, 0, 260, 600));
    assertThat(root.children().get(1).bounds()).isEqualTo(new Rect(260, 0, 740, 600));
  }

  @Example
  void aFixedSizeIsNotStretched() {
    var root = place(ui.row(ui.row().size(8, 8), ui.text("x")), 100, 40);
    assertThat(root.children().get(0).bounds()).isEqualTo(new Rect(0, 0, 8, 8));
    assertThat(root.children().get(1).bounds()).isEqualTo(new Rect(8, 0, 7, 40));
  }

  @Example
  void growAddsToTheBasis() {
    // basis 14 ("ab") + 1/2 of free (100 - 14 - 0) = 14 + 43 = 57; the spacer gets the other 43
    var root = place(ui.row(ui.text("ab").grow(1), ui.spacer(1)), 100, 20);
    assertThat(root.children().get(0).bounds().width()).isEqualTo(57f);
    assertThat(root.children().get(1).bounds().width()).isEqualTo(43f);
  }

  @Example
  void textWrapsToTheColumnWidthAndPushesTheNextChildDown() {
    // "hello world again" is 119 px on one line; in 80 px it wraps after "world": 2 lines of 17.5
    var root = place(ui.column(ui.text("hello world again"), ui.text("next")), 80, 200);
    assertThat(root.children().get(0).bounds()).isEqualTo(new Rect(0, 0, 80, 35));
    assertThat(root.children().get(1).bounds().y()).isEqualTo(35f);
  }

  @Example
  void aNestedFixedWidthColumnIsAsTallAsItsWrappedText() {
    var root =
        place(
            ui.row(ui.column(ui.text("hello world again")).width(80)).align(Align.START), 400, 400);
    assertThat(root.children().getFirst().bounds()).isEqualTo(new Rect(0, 0, 80, 35));
  }

  @Example
  void aGrowingColumnBesideABadgeShrinksAndItsTextWraps() {
    // badge 28 wide; the column grows into the other 72 px, so the 119 px sentence wraps to 3 lines
    var root =
        place(
            ui.row(ui.row().size(28, 28), ui.column(ui.text("hello world again")).grow(1))
                .align(Align.START),
            100,
            300);
    assertThat(root.children().get(1).bounds()).isEqualTo(new Rect(28, 0, 72, 52.5f));
  }

  @Example
  void maxWidthCapsAStretchedChildAndItsText() {
    var root = place(ui.column(ui.column(ui.text("hello world again")).maxWidth(80)), 400, 400);
    assertThat(root.children().getFirst().bounds()).isEqualTo(new Rect(0, 0, 80, 35));
  }

  @Example
  void anEmptyViewportIsAllowed() {
    assertThat(place(ui.row(ui.text("x")), 0, 0).bounds()).isEqualTo(new Rect(0, 0, 0, 0));
    assertThatThrownBy(() -> Size.of(-1, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("width");
  }
}
