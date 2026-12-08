package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import javax.imageio.ImageIO;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.Cycle;
import lotus.api.Drawing;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Offstage;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.motion.Spring;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterContainer;
import org.assertj.core.data.Offset;

/**
 * Opacity blends a box and its children as one layer; a shimmer lights only what the box drew,
 * where its band is; a flipbook draws the page of the moment, fitted in its box.
 */
class LayerPaintTest {

  private static final Color PAPER = Color.hex(0x808080);
  private static final Color RED = Color.hex(0xFF0000);
  private static final Color INK = Color.hex(0x000000);
  private static final Ui<String> UI = Ui.of();
  private static final SkiaText SKIA = SkiaText.inter();

  @AfterContainer
  static void closeFonts() {
    SKIA.close();
  }

  private static Headless<String, String> app(Node<String> content) {
    Program<String, String> program =
        Program.of("", Cmd.none(), (s, ui) -> UI.column(content), (s, msg) -> Next.of(msg));
    return Headless.start(program, Size.of(300, 100), TextMeasurer.monospace(), Platform.LINUX);
  }

  private static BufferedImage draw(Headless<String, String> app) throws IOException {
    return ImageIO.read(
        new ByteArrayInputStream(
            Snapshot.png(app.overlay(), SKIA, new RenderOptions(PAPER, Color.BLACK, 1))));
  }

  private static int[] rgb(BufferedImage image, int x, int y) {
    int c = image.getRGB(x, y);
    return new int[] {(c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF};
  }

  private static void near(int[] actual, int... expected) {
    for (int i = 0; i < 3; i++) {
      assertThat(actual[i]).isCloseTo(expected[i], Offset.offset(2));
    }
  }

  @Example
  void opacityBlendsTheBoxAndItsChildrenOverWhatIsBehind() throws IOException {
    var half =
        UI.row(UI.row().size(50, 40).background(INK)).size(100, 40).background(RED).opacity(0.5f);
    var image = draw(app(UI.column(half, UI.row().size(100, 40).background(RED))));
    near(rgb(image, 75, 20), 0xC0, 0x40, 0x40); // red over grey, half and half
    near(rgb(image, 25, 20), 0x40, 0x40, 0x40); // the child fades with its parent
    assertThat(rgb(image, 50, 60))
        .containsExactly(0xFF, 0x00, 0x00); // a box without opacity is untouched
    assertThat(rgb(image, 200, 20)).containsExactly(0x80, 0x80, 0x80);
  }

  @Example
  void aShimmerLightsTheBoxContentUnderItsBandOnly() throws IOException {
    // a 200-wide box drawing ink in its left half; the band is 40 wide and crosses 280 px a second
    var label =
        UI.row(UI.row().size(100, 40).background(INK))
            .size(200, 40)
            .cycle(new Cycle.Shimmer(RED, 40, 1));
    var overInk = draw(app(label).advance(Duration.ofNanos(Math.round(90.0 / 280 * 1e9))));
    assertThat(rgb(overInk, 50, 20)[0]).as("lit under the band").isGreaterThan(0xC0);
    assertThat(rgb(overInk, 5, 20)).as("away from the band").containsExactly(0, 0, 0);
    var overPaper = draw(app(label).advance(Duration.ofNanos(Math.round(190.0 / 280 * 1e9))));
    assertThat(rgb(overPaper, 150, 20))
        .as("nothing drawn there: nothing lit")
        .containsExactly(0x80, 0x80, 0x80);
    assertThat(rgb(overPaper, 50, 20)).containsExactly(0, 0, 0);
  }

  @Example
  void anEnteringBoxIsDrawnFaintAndOffItsPlaceThenAtIt() throws IOException {
    Program<Boolean, Boolean> program =
        Program.of(
            false,
            Cmd.none(),
            (shown, ui) ->
                Ui.<Boolean>of()
                    .column(
                        Ui.<Boolean>of().button("show", true).height(20),
                        shown
                            ? Ui.<Boolean>of()
                                .row()
                                .size(100, 40)
                                .background(RED)
                                .enter(Offstage.fade(new Spring(0.2, 0)).shifted(0, 10))
                                .key("box")
                            : Ui.<Boolean>of().row().key("none")),
            (s, msg) -> Next.of(msg));
    var app = Headless.start(program, Size.of(300, 100), TextMeasurer.monospace(), Platform.LINUX);
    app.press("show").frame().advance(Duration.ofMillis(40));
    var image =
        ImageIO.read(
            new ByteArrayInputStream(
                Snapshot.png(app.overlay(), SKIA, new RenderOptions(PAPER, Color.BLACK, 1))));
    assertThat(rgb(image, 50, 22))
        .as("its top edge has not arrived yet")
        .containsExactly(0x80, 0x80, 0x80);
    assertThat(rgb(image, 50, 45)[0]).as("faint red").isStrictlyBetween(0x80, 0xFF);
    app.idle();
    var rest =
        ImageIO.read(
            new ByteArrayInputStream(
                Snapshot.png(app.overlay(), SKIA, new RenderOptions(PAPER, Color.BLACK, 1))));
    assertThat(rgb(rest, 50, 22)).containsExactly(0xFF, 0, 0);
  }

  @Example
  void aFocusRingInAnEnteringBoxComesWithTheBoxNotBeforeIt() throws IOException {
    var accent = Color.hex(0x0000FF);
    var options = new RenderOptions(PAPER, Color.BLACK, accent, 1);
    Program<Boolean, Boolean> program =
        Program.of(
            false,
            Cmd.none(),
            (shown, ui) ->
                Ui.<Boolean>of()
                    .column(
                        shown
                            ? Ui.<Boolean>of()
                                .row(
                                    Ui.<Boolean>of()
                                        .input("", "", v -> true)
                                        .autofocus(true)
                                        .grow(1))
                                .size(200, 40)
                                .border(1, INK)
                                .enter(Offstage.fade(new Spring(0.2, 0)).scaled(0.9f))
                                .key("form")
                            : Ui.<Boolean>of().row().key("none"))
                    .padding(20),
            (s, msg) -> Next.of(msg));
    var app = Headless.start(program, Size.of(300, 100), TextMeasurer.monospace(), Platform.MAC);
    app.settle().send(true).frame();
    var ring = app.overlay().ring().orElseThrow().bounds();
    int x = Math.round(ring.x());
    int y = Math.round(ring.y() + ring.height() / 2);
    var opening =
        ImageIO.read(new ByteArrayInputStream(Snapshot.png(app.overlay(), SKIA, options)));
    assertThat(rgb(opening, x, y))
        .as("the box is not drawn yet, nor its ring")
        .containsExactly(0x80, 0x80, 0x80);
    app.idle();
    var rest = ImageIO.read(new ByteArrayInputStream(Snapshot.png(app.overlay(), SKIA, options)));
    assertThat(rgb(rest, x, y)[2]).as("the ring, once the box is there").isGreaterThan(0xC0);
  }

  private static Drawing square(float x) {
    return new Drawing(20, 10, List.of(Drawing.Path.filled("M" + x + " 0h10v10h-10z", RED)));
  }

  @Example
  void aFlipbookDrawsThePageOfTheMomentFittedInItsBox() throws IOException {
    var book = new Cycle.Frames(List.of(square(0), square(10)), 1);
    var app = app(UI.row().size(40, 20).cycle(book));
    var first = draw(app);
    near(rgb(first, 10, 10), 255, 0, 0);
    near(rgb(first, 30, 10), 0x80, 0x80, 0x80);
    app.advance(Duration.ofMillis(600));
    var second = draw(app);
    near(rgb(second, 10, 10), 0x80, 0x80, 0x80);
    near(rgb(second, 30, 10), 255, 0, 0);
  }
}
