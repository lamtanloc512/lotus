package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.GutterMark;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterContainer;

/**
 * A diff bar's pixels are where the gutter is: at the gutter's left edge, left of the numbers, on
 * the marked lines.
 */
class GutterMarksTest {

  private static final Color PAPER = Color.hex(0xFFFFFF);
  private static final Color GREEN = Color.hex(0x00B000);
  private static final Color BLUE = Color.hex(0x0000D0);
  private static final Color RED = Color.hex(0xD00000);
  private static final Ui<String> UI = Ui.of();
  private static final SkiaText SKIA = SkiaText.inter();

  @AfterContainer
  static void closeFonts() {
    SKIA.close();
  }

  private static Interaction.Overlay frame(List<GutterMark> marks, boolean minimap) {
    var text = new StringBuilder();
    for (int i = 0; i < 30; i++) {
      text.append("line ").append(i).append('\n');
    }
    Program<String, String> program =
        Program.of(
            "",
            Cmd.none(),
            (s, ui) ->
                UI.column(
                        UI.editor(text.toString(), t -> t)
                            .lineNumbers(true)
                            .minimap(minimap)
                            .gutterMarks(marks)
                            .gutter(Style.empty().background(PAPER))
                            .style(Style.empty().background(PAPER))
                            .grow(1))
                    .grow(1),
            (s, msg) -> Next.of(s));
    return Headless.start(program, Size.of(600, 200), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .overlay();
  }

  private static BufferedImage draw(Interaction.Overlay overlay) throws IOException {
    return ImageIO.read(
        new ByteArrayInputStream(
            Snapshot.png(overlay, SKIA, new RenderOptions(PAPER, Color.BLACK, 1))));
  }

  private static int rgb(BufferedImage image, float x, float y) {
    return image.getRGB((int) x, (int) y) & 0xFFFFFF;
  }

  @Example
  void barsAreDrawnInTheGutterOnTheirLinesOnly() throws IOException {
    var overlay = frame(List.of(new GutterMark(2, 4, GREEN), new GutterMark(8, 9, BLUE)), false);
    var view = overlay.editors().values().iterator().next();
    var image = draw(overlay);
    float edge = view.box().bounds().x() + view.gutter();
    float line = view.lineHeight();
    float middle = view.box().bounds().x() + 2.5f;
    assertThat(rgb(image, middle, 2 * line + 2)).isEqualTo(GREEN.argb() & 0xFFFFFF);
    assertThat(rgb(image, middle, 4 * line - 2)).isEqualTo(GREEN.argb() & 0xFFFFFF);
    assertThat(rgb(image, middle, 8 * line + line / 2)).isEqualTo(BLUE.argb() & 0xFFFFFF);
    assertThat(rgb(image, middle, 1 * line + line / 2))
        .as("a line above the mark")
        .isEqualTo(0xFFFFFF);
    assertThat(rgb(image, middle, 4 * line + line / 2))
        .as("a line below the mark")
        .isEqualTo(0xFFFFFF);
    assertThat(rgb(image, edge + 1, 3 * line))
        .as("the text area is not painted over")
        .isEqualTo(0xFFFFFF);
    assertThat(rgb(image, middle + 4, 3 * line))
        .as("beside the bar, in the gutter")
        .isEqualTo(0xFFFFFF);
  }

  @Example
  void aRemovalIsATriangleOnTheBoundary() throws IOException {
    var overlay = frame(List.of(new GutterMark(5, 5, RED)), false);
    var view = overlay.editors().values().iterator().next();
    var image = draw(overlay);
    float edge = view.box().bounds().x() + view.gutter();
    float boundary = 5 * view.lineHeight();
    float left = view.box().bounds().x();
    assertThat(rgb(image, left + 3, boundary)).isEqualTo(RED.argb() & 0xFFFFFF);
    assertThat(rgb(image, left + 3, boundary - view.lineHeight() / 2)).isEqualTo(0xFFFFFF);
  }

  @Example
  void theMinimapShowsATickAtItsLeftEdge() throws IOException {
    var overlay = frame(List.of(new GutterMark(10, 14, GREEN)), true);
    var mini = overlay.editors().values().iterator().next().minimap().orElseThrow();
    var image = draw(overlay);
    float y = mini.area().y() + 10 * 2 + 4;
    assertThat(rgb(image, mini.area().x() + 2, y)).isEqualTo(GREEN.argb() & 0xFFFFFF);
    assertThat(rgb(image, mini.area().x() + 2, mini.area().y() + 40))
        .isNotEqualTo(GREEN.argb() & 0xFFFFFF);
  }

  @Example
  void withoutMarksTheGutterIsPlain() throws IOException {
    var overlay = frame(List.of(), false);
    var view = overlay.editors().values().iterator().next();
    var image = draw(overlay);
    for (int row = 0; row < 8; row++) {
      assertThat(rgb(image, view.box().bounds().x() + 2.5f, row * view.lineHeight() + 2))
          .isEqualTo(0xFFFFFF);
    }
  }
}
