package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Cursor;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;

/**
 * Selecting rendered text with the mouse, as in a browser: a drag over selectable texts selects
 * from the press to the pointer, ⌘C copies it, and presses that do not move stay presses. The
 * monospace measurer makes every character 7 px wide and every line 17.5 px tall.
 */
class TextSelectionTest {

  private static final Ui<String> UI = Ui.of();

  /** The log of messages, and the streamed text at the end of the first paragraph. */
  record Model(List<String> log, String tail) {}

  private static Headless<Model, String> app() {
    Program<Model, String> program =
        Program.of(
            new Model(List.of(), ""),
            Cmd.none(),
            (m, ui) ->
                UI.column(
                    UI.column(
                            UI.row(UI.text("Hello "), UI.text("world."), UI.text(m.tail())).wraps(),
                            UI.text("Next line"),
                            UI.text("aaaa bbbb cccc").style(Style.empty().width(70)),
                            UI.button("Go", "go"),
                            m.log().contains("drop") ? UI.spacer() : UI.text("Last"),
                            UI.row(
                                    UI.text("inter"),
                                    UI.text("national "),
                                    UI.row(UI.text("code")).padding(4),
                                    UI.text(" words"))
                                .wraps(),
                            UI.row(UI.text("chip"), UI.text("other")).wraps().gap(8),
                            UI.row(
                                UI.row(UI.text("left "), UI.text("cell")).wraps().padding(6),
                                UI.row(UI.text("right "), UI.text("cell")).wraps().padding(6)))
                        .selectable(),
                    UI.text("Not selectable"),
                    UI.input("", "type", s -> "typed " + s)),
            (m, msg) ->
                switch (msg) {
                  case "more" -> Next.of(new Model(m.log(), m.tail() + "more "));
                  case "less" -> Next.of(new Model(m.log(), ""));
                  default -> {
                    var log = new ArrayList<>(m.log());
                    log.add(msg);
                    yield Next.of(new Model(log, m.tail()));
                  }
                });
    return Headless.start(program, Size.of(400, 300), Trees.TEXT, Platform.MAC).settle();
  }

  private static Rect boundsOf(Headless<?, ?> app, String label) {
    var found = new ArrayList<Rect>();
    find(app.measured().root(), label, found);
    return found.getFirst();
  }

  private static void find(LayoutBox<?> box, String label, List<Rect> found) {
    if (box.content() instanceof Node.Text<?> t && t.content().equals(label)) {
      found.add(box.bounds());
    }
    box.children().forEach(c -> find(c, label, found));
  }

  /**
   * The point just right of the left edge of character {@code index} of {@code label}, on its first
   * line.
   */
  private static Point at(Headless<?, ?> app, String label, int index) {
    var r = boundsOf(app, label);
    return Point.of(r.x() + index * 7 + 1, r.y() + 8);
  }

  private static void drag(Headless<?, ?> app, Point from, Point to) {
    app.down(from.x(), from.y())
        .hover((from.x() + to.x()) / 2, (from.y() + to.y()) / 2)
        .hover(to.x(), to.y())
        .up(to.x(), to.y());
  }

  @Example
  void aDragAcrossTextsSelectsThemAndCopyCopiesThem() {
    var app = app();
    drag(app, at(app, "Hello ", 1), at(app, "Next line", 4));
    assertThat(app.selectedText()).isEqualTo("ello world.\nNext");
    assertThat(app.dump())
        .contains("selected /0/0/0 1..6 \"ello \"")
        .contains("selected /0/1 0..4 \"Next\"");
    app.key("mod-c");
    assertThat(app.clipboard()).isEqualTo("ello world.\nNext");
  }

  @Example
  void aDragBackwardsSelectsTheSame() {
    var app = app();
    drag(app, at(app, "Next line", 4), at(app, "Hello ", 1));
    assertThat(app.selectedText()).isEqualTo("ello world.\nNext");
  }

  @Example
  void betweenTextsTheDragReachesTheNearestOne() {
    var app = app();
    var right = boundsOf(app, "world.");
    drag(
        app,
        at(app, "Hello ", 0),
        Point.of(right.right() + 150, right.y() + 8)); // far right of the first row
    assertThat(app.selectedText()).isEqualTo("Hello world.");
  }

  @Example
  void aPressThatDoesNotMoveIsAPress() {
    var app = app();
    app.press("Go").frame();
    assertThat(app.state().log()).containsExactly("go");
    assertThat(app.interaction().textSelection()).isEmpty();
  }

  @Example
  void aDragFromAButtonSelectsAndPressesNothing() {
    var app = app();
    var go = boundsOf(app, "Go");
    drag(app, Point.of(go.x() + 1, go.y() + 4), at(app, "Hello ", 0));
    app.frame();
    assertThat(app.state().log()).isEmpty();
    assertThat(app.selectedText()).startsWith("Hello world.\nNext line\n");
  }

  @Example
  void aPressElsewhereClearsTheSelection() {
    var app = app();
    drag(app, at(app, "Hello ", 0), at(app, "Hello ", 5));
    assertThat(app.selectedText()).isEqualTo("Hello");
    var other = at(app, "Not selectable", 2);
    app.click(other.x(), other.y());
    assertThat(app.interaction().textSelection()).isEmpty();
    drag(app, at(app, "Hello ", 0), at(app, "Hello ", 5));
    var on = at(app, "Next line", 2);
    app.click(on.x(), on.y());
    assertThat(app.interaction().textSelection()).isEmpty();
  }

  @Example
  void aDoubleClickSelectsAWordAndATripleClickTheText() {
    var app = app();
    var p = at(app, "Next line", 6);
    app.click(p.x(), p.y()).click(p.x(), p.y());
    assertThat(app.selectedText()).isEqualTo("line");
    app.click(p.x(), p.y());
    assertThat(app.selectedText()).isEqualTo("Next line");
  }

  @Example
  void aDoubleClickSelectsTheWordThoughItIsCutAcrossTexts() {
    var app = app();
    var p = at(app, "inter", 2);
    app.click(p.x(), p.y()).click(p.x(), p.y());
    assertThat(app.selectedText()).isEqualTo("international");
    var q = at(app, "national ", 3);
    app.advance(Duration.ofSeconds(1)).click(q.x(), q.y()).click(q.x(), q.y());
    assertThat(app.selectedText()).isEqualTo("international");
  }

  @Example
  void aTripleClickSelectsTheParagraphOfARowThatWraps() {
    var app = app();
    var p = at(app, "Hello ", 2);
    app.click(p.x(), p.y()).click(p.x(), p.y()).click(p.x(), p.y());
    assertThat(app.selectedText()).isEqualTo("Hello world.");
    var q = at(app, "national ", 3);
    app.advance(Duration.ofSeconds(1));
    app.click(q.x(), q.y()).click(q.x(), q.y()).click(q.x(), q.y());
    assertThat(app.selectedText()).isEqualTo("international code words");
  }

  @Example
  void aDoubleClickBesideATextOfAParagraphSelectsTheNearestWord() {
    var app = app();
    var code = boundsOf(app, "code");
    app.click(code.x() - 2, code.y() + 8).click(code.x() - 2, code.y() + 8);
    assertThat(app.selectedText()).isEqualTo("code");
    app.advance(Duration.ofSeconds(1));
    app.click(code.right() + 2, code.y() + 8).click(code.right() + 2, code.y() + 8);
    assertThat(app.selectedText()).isEqualTo("code");
  }

  @Example
  void aDoubleClickBesideAParagraphSelectsInItNotInTheOneBeforeIt() {
    var app = app();
    var right = boundsOf(app, "right ");
    app.click(right.x() - 3, right.y() + 8).click(right.x() - 3, right.y() + 8);
    assertThat(app.selectedText()).isEqualTo("right");
    app.click(right.x() - 3, right.y() + 8);
    assertThat(app.selectedText()).isEqualTo("right cell");
  }

  @Example
  void aRowThatWrapsWithAGapIsChipsNotAParagraph() {
    var app = app();
    var chip = boundsOf(app, "chip");
    app.click(chip.x() + 8, chip.y() + 8).click(chip.x() + 8, chip.y() + 8);
    assertThat(app.selectedText()).isEqualTo("chip");
    app.click(chip.x() + 8, chip.y() + 8);
    assertThat(app.selectedText()).isEqualTo("chip");
  }

  @Example
  void aDoubleClickOutsideEveryParagraphSelectsNothing() {
    var app = app();
    var go = boundsOf(app, "Go");
    app.click(go.right() + 150, go.y() + 4).click(go.right() + 150, go.y() + 4);
    assertThat(app.interaction().textSelection()).isEmpty();
  }

  @Example
  void aPointOnTheSecondLineOfAWrappedTextIsOnThatLine() {
    var app = app();
    var r = boundsOf(app, "aaaa bbbb cccc");
    assertThat(r.height()).isEqualTo(35); // "aaaa bbbb" and "cccc"
    var piece =
        TextSelections.pieces(app.measured()).stream()
            .filter(p -> p.content().equals("aaaa bbbb cccc"))
            .findFirst()
            .orElseThrow();
    assertThat(
            TextSelections.indexIn(
                piece, Point.of(r.x() + 2 * 7 + 1, r.y() + 17.5f + 5), Trees.TEXT))
        .isEqualTo(12);
    drag(app, Point.of(r.x(), r.y() + 5), Point.of(r.x() + 2 * 7 + 1, r.y() + 17.5f + 5));
    assertThat(app.selectedText()).isEqualTo("aaaa bbbb cc");
    var lit =
        app.overlay().selectedIn(app.measured().root().children().getFirst().children().get(2));
    assertThat(lit)
        .containsExactly(
            new Rect(r.x(), r.y(), 70, 17.5f), new Rect(r.x(), r.y() + 17.5f, 14, 17.5f));
  }

  @Example
  void streamedTextKeepsTheSelectionAndAGoneTextDropsIt() {
    var app = app();
    drag(app, at(app, "Hello ", 0), at(app, "world.", 3));
    app.send("more").settle().send("more").settle();
    assertThat(app.selectedText()).isEqualTo("Hello wor");
    drag(app, at(app, "Next line", 0), at(app, "Last", 2));
    assertThat(app.selectedText()).startsWith("Next line\n").endsWith("\nLa");
    app.send("drop").settle();
    assertThat(app.interaction().textSelection()).isEmpty();
  }

  @Example
  void aShrunkTextKeepsTheSelectionWithinIt() {
    var app = app();
    app.send("more").settle();
    drag(app, at(app, "Hello ", 0), at(app, "more ", 4));
    assertThat(app.selectedText()).isEqualTo("Hello world.more");
    app.send("less").settle();
    assertThat(app.selectedText()).isEqualTo("Hello world.");
  }

  @Example
  void escapeClearsTheSelectionAndCopyWithNoneCopiesNothing() {
    var app = app();
    drag(app, at(app, "Hello ", 0), at(app, "Hello ", 5));
    app.key("mod-c");
    assertThat(app.clipboard()).isEqualTo("Hello");
    app.clipboard("");
    app.key("escape");
    assertThat(app.interaction().textSelection()).isEmpty();
    app.key("mod-c");
    assertThat(app.clipboard()).isEmpty();
  }

  @Example
  void theIBeamIsOverSelectableTextAndNotOverItsButtons() {
    var app = app();
    var p = at(app, "Next line", 2);
    app.hover(p.x(), p.y());
    assertThat(app.cursor()).isEqualTo(Cursor.TEXT);
    var go = boundsOf(app, "Go");
    app.hover(go.x() + 1, go.y() + 4);
    assertThat(app.cursor()).isEqualTo(Cursor.ARROW);
    var other = at(app, "Not selectable", 2);
    app.hover(other.x(), other.y());
    assertThat(app.cursor()).isEqualTo(Cursor.ARROW);
  }

  @Example
  void aDragKeepsTheIBeamOffTheText() {
    var app = app();
    var from = at(app, "Hello ", 0);
    var other = at(app, "Not selectable", 2);
    app.down(from.x(), from.y()).hover(other.x(), other.y());
    assertThat(app.cursor()).isEqualTo(Cursor.TEXT);
    app.up(other.x(), other.y());
    assertThat(app.cursor()).isEqualTo(Cursor.ARROW);
  }
}
