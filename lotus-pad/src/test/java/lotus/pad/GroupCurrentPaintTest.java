package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;
import lotus.api.Align;
import lotus.api.Color;
import lotus.core.Layout;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Colors;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterContainer;

/**
 * A group's shown tab is filled with the theme's selected colour over the strip, untinted by the
 * group's hue, even where that colour is see-through (Lotus's looks).
 */
class GroupCurrentPaintTest {

  private static final SkiaText SKIA = SkiaText.inter();
  private static final Color HUE = Color.hex(0x9E9D24);

  @AfterContainer
  static void closeFonts() {
    SKIA.close();
  }

  private static void assertUntinted(Theme theme) throws IOException {
    Kit<String> k = Kit.of(theme);
    var tab = k.ui().row().width(160).height(28);
    var tree = k.ui().column(k.groupCurrent(HUE, tab)).align(Align.START);
    var measured = Layout.measure(tree, Size.of(200, 60), TextMeasurer.monospace());
    var ground = theme.muted();
    BufferedImage shot =
        ImageIO.read(
            new ByteArrayInputStream(
                Snapshot.png(measured, SKIA, new RenderOptions(ground, theme.foreground(), 1))));
    var box = measured.root().children().getFirst().bounds();
    int x = (int) (box.x() + box.width() / 2);
    int y = (int) (box.y() + box.height() / 2);
    int expected = Colors.over(theme.selected(), ground).argb() & 0xFFFFFF;
    int actual = shot.getRGB(x, y) & 0xFFFFFF;
    for (int shift : new int[] {16, 8, 0}) {
      assertThat(Math.abs((actual >> shift & 0xFF) - (expected >> shift & 0xFF)))
          .as("channel at %d of %06X against %06X", shift, actual, expected)
          .isLessThanOrEqualTo(2);
    }
  }

  /**
   * The group's line, which runs under its other members, is hidden under the shown tab: the pixel
   * just above the group's bottom edge, in the middle of the shown tab, is the tab's fill.
   */
  private static void assertLineHidden(Theme theme) throws IOException {
    Kit<String> k = Kit.of(theme);
    var tab = k.ui().row().width(160).height(28);
    var group =
        k.group(
            HUE,
            List.of(
                k.groupMember(HUE, k.ui().row().width(40).height(28), Kit.Beside.BEFORE).key("a"),
                k.groupCurrent(HUE, tab).key("b"),
                k.groupEnd(HUE, true).key("c")));
    var tree = k.ui().column(group).align(Align.START);
    var measured = Layout.measure(tree, Size.of(320, 80), TextMeasurer.monospace());
    var ground = theme.muted();
    BufferedImage shot =
        ImageIO.read(
            new ByteArrayInputStream(
                Snapshot.png(measured, SKIA, new RenderOptions(ground, theme.foreground(), 1))));
    var whole = measured.root().children().getFirst().bounds();
    var shown = measured.root().children().getFirst().children().get(1).children().get(1).bounds();
    int x = (int) (shown.x() + shown.width() / 2);
    int y = (int) (whole.y() + whole.height() - 1);
    int expected = Colors.over(theme.selected(), ground).argb() & 0xFFFFFF;
    int actual = shot.getRGB(x, y) & 0xFFFFFF;
    for (int shift : new int[] {16, 8, 0}) {
      assertThat(Math.abs((actual >> shift & 0xFF) - (expected >> shift & 0xFF)))
          .as("channel at %d of %06X against %06X", shift, actual, expected)
          .isLessThanOrEqualTo(2);
    }
  }

  @Example
  void theGroupsLineIsHiddenUnderTheShownTabInLotusLight() throws IOException {
    assertLineHidden(Theme.light());
  }

  @Example
  void theGroupsLineIsHiddenUnderTheShownTabInLotusDark() throws IOException {
    assertLineHidden(Theme.dark());
  }

  @Example
  void aSeeThroughSelectedShowsNoHueInLotusLight() throws IOException {
    assertThat(Theme.light().selected().alpha()).isLessThan(255);
    assertUntinted(Theme.light());
  }

  @Example
  void aSeeThroughSelectedShowsNoHueInLotusDark() throws IOException {
    assertUntinted(Theme.dark());
  }
}
