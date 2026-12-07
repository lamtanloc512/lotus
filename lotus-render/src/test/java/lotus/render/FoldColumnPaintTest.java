package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import lotus.api.Cmd;
import lotus.api.Color;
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
 * A fold's chevron is drawn in its column after the numbers: open ones only under the pointer,
 * closed ones always.
 */
class FoldColumnPaintTest {

  private static final Color PAPER = Color.hex(0xFFFFFF);
  private static final Ui<String> UI = Ui.of();
  private static final SkiaText SKIA = SkiaText.inter();

  @AfterContainer
  static void closeFonts() {
    SKIA.close();
  }

  private static Headless<String, String> app() {
    Program<String, String> program =
        Program.of(
            "",
            Cmd.none(),
            (s, ui) ->
                UI.column(
                        UI.editor("def f():\n    a = 1\n    b = 2\nx = 1\n", t -> t)
                            .lineNumbers(true)
                            .minimap(false)
                            .folding(true)
                            .style(Style.empty().background(PAPER))
                            .grow(1))
                    .grow(1),
            (s, msg) -> Next.of(s));
    return Headless.start(program, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  private static boolean inked(Headless<String, String> app) throws IOException {
    var overlay = app.overlay();
    var view = overlay.editors().values().iterator().next();
    BufferedImage image =
        ImageIO.read(
            new ByteArrayInputStream(
                Snapshot.png(overlay, SKIA, new RenderOptions(PAPER, Color.BLACK, 1))));
    var cell = view.gutterView().folds();
    for (int x = (int) cell.x(); x < cell.x() + cell.width(); x++) {
      for (int y = (int) view.rows().getFirst().y();
          y < view.rows().getFirst().y() + view.lineHeight();
          y++) {
        if ((image.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
          return true;
        }
      }
    }
    return false;
  }

  @Example
  void anOpenChevronShowsOnlyWhileThePointerIsOverTheGutter() throws IOException {
    var app = app();
    assertThat(inked(app)).as("pointer away").isFalse();
    var view = app.overlay().editors().values().iterator().next();
    app.hover(view.box().bounds().x() + 4, view.box().bounds().y() + 60).frame();
    assertThat(inked(app)).as("pointer on the gutter").isTrue();
  }

  @Example
  void aClosedChevronAlwaysShows() throws IOException {
    var app = app();
    var view = app.overlay().editors().values().iterator().next();
    var cell = view.gutterView().folds();
    app.click(cell.x() + cell.width() / 2, view.rows().getFirst().y() + view.lineHeight() / 2)
        .frame();
    app.hover(view.box().bounds().x() + 200, view.box().bounds().y() + 150).frame();
    assertThat(app.overlay().editors().values().iterator().next().rows().getFirst().fold())
        .isEqualTo(Interaction.FoldMark.FOLDED);
    assertThat(inked(app)).isTrue();
  }
}
