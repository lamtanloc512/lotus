package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Example;

/** A real pointer pressed, moved and released over an editor's minimap. */
class MinimapDragTest {

  private static final Ui<Object> UI = Ui.of();

  private static Headless<List<Object>, Object> editor(int lines) {
    var text = new StringBuilder();
    for (int i = 0; i < lines; i++) {
      text.append("line ").append(i).append(" of text\n");
    }
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            Cmd.none(),
            (log, ui) ->
                UI.column(
                        UI.editor(text.toString(), t -> t)
                            .minimap(true)
                            .onHover((i, a) -> "hover:" + i)
                            .grow(1))
                    .grow(1),
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    return Headless.start(program, Size.of(600, 300), Trees.TEXT, Platform.MAC).settle();
  }

  private static Interaction.EditorView view(Headless<List<Object>, Object> app) {
    return app.overlay().editors().values().iterator().next();
  }

  private static Rect band(Headless<List<Object>, Object> app) {
    return view(app).minimap().orElseThrow().viewport();
  }

  private static float scrollY(Headless<List<Object>, Object> app) {
    return app.interaction().areas().values().iterator().next().scrollY();
  }

  private static float stripX(Headless<List<Object>, Object> app) {
    return view(app).minimap().orElseThrow().area().x();
  }

  private static List<Object> hovers(Headless<List<Object>, Object> app) {
    return app.state().stream()
        .filter(m -> m instanceof String s && s.startsWith("hover:"))
        .toList();
  }

  /**
   * A word after blanks that reach past the strip's width draws no block, rather than one of
   * negative width.
   */
  @Example
  void aWordPastTheStripsEdgeDrawsNothing() {
    Program<String, String> program =
        Program.of(
            "",
            Cmd.none(),
            (s, ui) ->
                Ui.<String>of()
                    .column(
                        Ui.<String>of()
                            .editor("short\n" + " ".repeat(80) + "far // " + "x".repeat(10), t -> t)
                            .minimap(true)
                            .grow(1))
                    .grow(1),
            (s, m) -> Next.of(m));
    var app = Headless.start(program, Size.of(600, 300), Trees.TEXT, Platform.MAC).settle();
    var mini = app.overlay().editors().values().iterator().next().minimap().orElseThrow();
    assertThat(mini.blocks())
        .isNotEmpty()
        .allSatisfy(b -> {
          assertThat(b.rect().width()).isPositive();
          assertThat(b.rect().right()).isLessThanOrEqualTo(mini.area().right());
        });
  }

  /**
   * Behaviour 1: the band keeps the offset under the pointer that it had at the press, and does not
   * jump.
   */
  @Example
  void draggingTheBandMovesItWithThePointer() {
    var app = editor(400);
    float x = stripX(app) + 20;
    float y = band(app).y() + 12;
    app.down(x, y).frame();
    assertThat(scrollY(app)).isZero();
    float held = y - band(app).y();
    for (float to : new float[] {y + 30, y + 90, y + 40}) {
      app.hover(x, to).frame();
      assertThat(to - band(app).y()).isCloseTo(held, within(0.01f));
    }
    assertThat(scrollY(app)).isPositive();
    app.up(x, y + 40).frame();
  }

  /** Behaviour 1 for a band that is not at the top. */
  @Example
  void grabbingTheBandInTheMiddleDoesNotJumpIt() {
    var app = editor(400);
    float x = stripX(app) + 20;
    app.click(x, 280).frame();
    var before = band(app);
    float scrolled = scrollY(app);
    float y = before.y() + before.height() / 3;
    app.down(x, y).frame();
    assertThat(scrollY(app)).isEqualTo(scrolled);
    assertThat(band(app)).isEqualTo(before);
    app.hover(x, y - 25).frame();
    assertThat(band(app).y()).isCloseTo(before.y() - 25, within(0.01f));
  }

  /**
   * Behaviour 2: a press off the band brings the line drawn under the pointer to the middle of the
   * editor, also in a file whose miniature is a sliding window; dragging on moves from there
   * without a jump.
   */
  @Example
  void pressingOffTheBandGoesToTheLineUnderItAndKeepsFollowing() {
    var app = editor(400); // 800 px of miniature in a 300 px strip: a window of it
    float x = stripX(app) + 20;
    float lineHeight = view(app).lineHeight();
    app.down(x, 200).frame();
    float centred =
        100 * lineHeight
            + lineHeight / 2
            - 150; // line 100 is drawn at 200 when the window is at the top
    assertThat(scrollY(app)).isCloseTo(centred, within(0.01f));
    var shown = view(app).rows().stream().filter(r -> r.number() == 101).findFirst().orElseThrow();
    assertThat(shown.y() + lineHeight / 2 - view(app).box().bounds().y())
        .isCloseTo(150, within(1f));
    app.hover(x, 200).frame();
    assertThat(scrollY(app)).as("no jump").isCloseTo(centred, within(0.01f));
    app.hover(x, 230).frame();
    assertThat(scrollY(app)).isGreaterThan(centred);
    app.up(x, 230).frame();
  }

  /** Behaviour 2, for a file the strip shows whole: the line under the pointer in the middle. */
  @Example
  void aClickScrollsToTheLineUnderThePointer() {
    var app = editor(60); // 120 px of miniature in a 300 px strip
    float lineHeight = view(app).lineHeight();
    float max = 60 * lineHeight - 300;
    assertThat(max).isPositive();
    float y = 101;
    app.click(stripX(app) + 20, y).frame();
    float centred = Math.clamp(50 * lineHeight + lineHeight / 2 - 150, 0, max);
    assertThat(scrollY(app)).isCloseTo(centred, within(0.05f));
  }

  /**
   * Behaviour 3: the drag goes on beside the strip, above it and below it, clamps, and ends at the
   * release.
   */
  @Example
  void theDragSurvivesLeavingTheStripAndEndsOnRelease() {
    var app = editor(400);
    float x = stripX(app) + 20;
    app.down(x, 150).frame();
    app.hover(x, 200).frame();
    float inside = scrollY(app);
    app.hover(20, 200).frame(); // far to the left, over the text
    assertThat(scrollY(app)).isEqualTo(inside);
    app.hover(20, 250).frame();
    assertThat(scrollY(app)).isGreaterThan(inside);
    app.hover(x + 400, 5000).frame(); // beyond the window, below
    float max = scrollY(app);
    assertThat(view(app).rows().getLast().number()).isEqualTo(401); // the text ends with a newline
    app.hover(20, -3000).frame(); // above
    assertThat(scrollY(app)).isZero();
    app.hover(x, 150).frame();
    assertThat(scrollY(app)).isPositive().isLessThan(max);
    app.up(20, 150).frame();
    float after = scrollY(app);
    app.hover(x, 280).hover(20, 100).frame();
    assertThat(scrollY(app)).isEqualTo(after);
  }

  /** Behaviour 3: no text gets selected, no hover card opens, the caret stays. */
  @Example
  void theDragSelectsNothingAndOpensNoHover() {
    var app = editor(400);
    float x = stripX(app) + 20;
    app.down(x, 150).frame();
    app.hover(x - 60, 200).frame();
    app.hover(80, 220).frame();
    app.advance(Duration.ofSeconds(2)).frame();
    app.hover(81, 221).advance(Duration.ofSeconds(2)).frame();
    app.up(81, 221).frame();
    assertThat(view(app).selection()).isEmpty();
    assertThat(app.interaction().area().orElseThrow().edit().hasSelection()).isFalse();
    assertThat(app.interaction().area().orElseThrow().edit().caret()).isZero();
    assertThat(hovers(app)).isEmpty();
    assertThat(app.interaction().selecting()).isFalse();
  }

  /**
   * Behaviour 3: while the button is held, the pointer counts as in the strip: nothing else reacts.
   */
  @Example
  void whileDraggingThePointerCountsAsInTheStrip() {
    var app = editor(400);
    float x = stripX(app) + 20;
    app.down(x, 150).hover(20, 60).frame();
    assertThat(app.interaction().hover().orElseThrow().x())
        .isBetween(stripX(app), stripX(app) + 96);
    app.up(20, 60).frame();
    assertThat(app.interaction().hover().orElseThrow().x()).isEqualTo(20);
  }

  /** Behaviour 4: a file shorter than the editor has nothing to scroll. */
  @Example
  void aShortFileDoesNotScroll() {
    var app = editor(5);
    float x = stripX(app) + 20;
    app.down(x, 4).hover(x, 200).hover(x, 5).frame();
    assertThat(scrollY(app)).isZero();
    app.click(x, 250).frame();
    assertThat(scrollY(app)).isZero();
  }

  /**
   * Behaviour 4: a file whose miniature is taller than the strip shows a window of it, and the drag
   * matches it.
   */
  @Example
  void aVeryLongFileShowsAWindowAndTheDragReachesBothEnds() {
    var app = editor(5000);
    var mini = view(app).minimap().orElseThrow();
    float x = stripX(app) + 20;
    assertThat(mini.viewport().y()).isZero();
    app.down(x, 10).frame();
    app.hover(x, 5000).frame();
    var band = band(app);
    assertThat(view(app).rows().getLast().number()).isEqualTo(5001);
    assertThat(band.y() + band.height())
        .isCloseTo(300, within(0.01f)); // the band ends at the strip's end
    assertThat(view(app).minimap().orElseThrow().blocks()).isNotEmpty();
    assertThat(
            view(app).minimap().orElseThrow().blocks().stream()
                .mapToDouble(b -> b.rect().y())
                .max()
                .orElseThrow())
        .isLessThanOrEqualTo(300);
    app.hover(x, -5000).frame();
    assertThat(scrollY(app)).isZero();
    assertThat(band(app).y()).isZero();
    app.hover(x, 150).frame();
    var mid = band(app);
    assertThat(mid.y()).isCloseTo(150 - 10, within(0.5f)); // grabbed 10 px below the band's top
    app.up(x, 150).frame();
  }

  /** Behaviour 5: the wheel over the minimap scrolls as it does over the text. */
  @Example
  void theWheelScrollsOverTheMinimapAsOverTheText() {
    var overMini = editor(400);
    overMini.scroll(stripX(overMini) + 20, 100, 120).frame();
    var overText = editor(400);
    overText.scroll(100, 100, 120).frame();
    assertThat(scrollY(overMini)).isEqualTo(120f).isEqualTo(scrollY(overText));
  }

  /**
   * In a file whose miniature is longer than the strip, a press off the band keeps the miniature
   * still while the button is held: the band comes under the pointer around the line pressed. Let
   * go, the miniature eases back to where the scroll puts it, and the scroll stays.
   */
  @Example
  void aPressHoldsTheMiniatureStillAndItEasesBackAfter() {
    var app = editor(3000);
    float x = stripX(app) + 10;
    float y = 200;
    assertThat(band(app).contains(Point.of(x, y))).as("off the band").isFalse();
    app.down(x, y).frame();
    float pressed = scrollY(app);
    assertThat(pressed).isPositive();
    assertThat(band(app).contains(Point.of(x, y))).as("the band under the pointer").isTrue();
    app.up(x, y).frame();
    app.idle();
    assertThat(scrollY(app)).isEqualTo(pressed);
    assertThat(app.moving()).isFalse();
    var same = editor(3000);
    same.scroll(x - 100, y, pressed);
    assertThat(scrollY(same)).isEqualTo(pressed);
    assertThat(band(app)).as("drawn where the scroll puts it").isEqualTo(band(same));
  }
}
