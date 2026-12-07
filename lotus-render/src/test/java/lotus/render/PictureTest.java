package lotus.render;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.humbleui.skija.EncoderWEBP;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import javax.imageio.ImageIO;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Image;
import lotus.api.Node;
import lotus.api.Ui;
import lotus.core.Layout;
import lotus.core.Measured;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.core.TreeDump;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterContainer;

/**
 * Pictures in snapshots: their pixels where layout puts them, decoded once, freed when dropped,
 * never a throw.
 */
class PictureTest {

  private static final Color BG = Color.hex(0xFFFFFF);
  private static final int RED = 0xE03010;
  private static final Ui<String> UI = Ui.of();
  private static final TextMeasurer TEXT = TextMeasurer.monospace();
  private static final SkiaText SKIA = SkiaText.inter();

  @AfterContainer
  static void closeFonts() {
    SKIA.close();
  }

  // ---- tiny pictures, made here
  // ----------------------------------------------------------------------

  /** A solid {@code rgb} picture in {@code format}, written by the JDK (or Skia, for WebP). */
  static byte[] solid(Image.Format format, int w, int h, int rgb) throws IOException {
    if (format == Image.Format.WEBP) {
      try (var surface = Surface.makeRaster(ImageInfo.makeN32Premul(w, h))) {
        surface.getCanvas().clear(0xFF000000 | rgb);
        try (var image = surface.makeImageSnapshot();
            var data = EncoderWEBP.encode(image)) {
          return data.getBytes();
        }
      }
    }
    var picture = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    for (int x = 0; x < w; x++) {
      for (int y = 0; y < h; y++) {
        picture.setRGB(x, y, rgb);
      }
    }
    var out = new ByteArrayOutputStream();
    var name =
        switch (format) {
          case PNG -> "png";
          case JPEG -> "jpeg";
          case GIF -> "gif";
          case BMP -> "bmp";
          case WEBP -> throw new IllegalStateException("written by Skia above");
        };
    assertThat(ImageIO.write(picture, name, out)).as("the JDK writes " + name).isTrue();
    return out.toByteArray();
  }

  private static BufferedImage snapshot(Measured<String> measured) throws IOException {
    return ImageIO.read(
        new ByteArrayInputStream(
            Snapshot.png(measured, SKIA, new RenderOptions(BG, Color.BLACK, 1))));
  }

  private static int rgb(BufferedImage image, int x, int y) {
    return image.getRGB(x, y) & 0xFFFFFF;
  }

  private static boolean near(int a, int b, int tolerance) {
    for (int shift = 0; shift <= 16; shift += 8) {
      if (Math.abs((a >> shift & 0xFF) - (b >> shift & 0xFF)) > tolerance) {
        return false;
      }
    }
    return true;
  }

  // ---- the tests
  // -------------------------------------------------------------------------------------

  @Example
  void aSolidPictureCoversExactlyTheBoxTheLayoutGaveIt() throws IOException {
    var image = Image.of(solid(Image.Format.PNG, 20, 10, RED)).orElseThrow();
    var tree = UI.column(UI.picture(image).width(40)).padding(10).align(Align.START);
    var measured = Layout.measure(tree, Size.of(100, 60), TEXT);
    var box = measured.root().children().getFirst().bounds();
    assertThat(box).isEqualTo(new Rect(10, 10, 40, 20));
    var shot = snapshot(measured);
    for (int x = 0; x < 100; x++) {
      for (int y = 0; y < 60; y++) {
        boolean inside = x >= 10 && x < 50 && y >= 10 && y < 30;
        assertThat(rgb(shot, x, y))
            .as("pixel %d,%d", x, y)
            .isEqualTo(inside ? RED : BG.argb() & 0xFFFFFF);
      }
    }
  }

  @Example
  void everyFormatDecodesToItsPixels() throws IOException {
    for (var format : Image.Format.values()) {
      var image = Image.of(solid(format, 8, 6, RED)).orElseThrow();
      assertThat(image.format()).isEqualTo(format);
      assertThat(image.width()).isEqualTo(8);
      assertThat(image.height()).isEqualTo(6);
      var shot =
          snapshot(
              Layout.measure(
                  UI.column(UI.picture(image)).align(Align.START), Size.of(20, 20), TEXT));
      int tolerance = format == Image.Format.JPEG ? 12 : 2; // JPEG is lossy
      assertThat(near(rgb(shot, 4, 3), RED, tolerance))
          .as(format + " drew " + Integer.toHexString(rgb(shot, 4, 3)))
          .isTrue();
      assertThat(rgb(shot, 12, 12)).as(format + " stays in its box").isEqualTo(0xFFFFFF);
    }
  }

  @Example
  void aPictureIsDecodedOnceHoweverManyFramesShowIt() throws IOException {
    var image = Image.of(solid(Image.Format.PNG, 4, 4, RED)).orElseThrow();
    long before = PictureCache.SHARED.decodes();
    for (int frame = 0; frame < 5; frame++) {
      snapshot(Layout.measure(UI.column(UI.picture(image)), Size.of(10, 10), TEXT));
    }
    assertThat(PictureCache.SHARED.decodes() - before).isEqualTo(1);
  }

  @Example
  void aBrokenOrHugePictureDrawsAQuietPlaceholderAndNeverThrows() throws IOException {
    var header =
        ByteBuffer.allocate(64)
            .put(
                new byte[] {
                  (byte) 0x89,
                  'P',
                  'N',
                  'G',
                  '\r',
                  '\n',
                  0x1A,
                  '\n',
                  0,
                  0,
                  0,
                  13,
                  'I',
                  'H',
                  'D',
                  'R'
                })
            .putInt(30)
            .putInt(20)
            .array(); // a good header, then nothing a decoder takes
    var broken = Image.of(header).orElseThrow();
    var huge = ByteBuffer.allocate(64).put(header, 0, 16).putInt(30_000).putInt(30_000).array();
    for (var image : new Image[] {broken, Image.of(huge).orElseThrow()}) {
      var tree = UI.column(UI.picture(image).size(30, 20)).align(Align.START);
      var shot = snapshot(Layout.measure(tree, Size.of(40, 40), TEXT));
      int inside = rgb(shot, 15, 10);
      assertThat(inside).as("a faint tile").isNotEqualTo(0xFFFFFF);
      assertThat(near(inside, 0xFFFFFF, 30)).as("but quiet").isTrue();
      assertThat(rgb(shot, 35, 35)).isEqualTo(0xFFFFFF);
    }
  }

  @Example
  void thePixelsOfAPictureNobodyHoldsAreFreed() throws Exception {
    var held = Image.of(solid(Image.Format.PNG, 8, 8, RED)).orElseThrow();
    PictureCache.SHARED.get(held);
    showOnce(solid(Image.Format.PNG, 16, 16, RED));
    int shown = PictureCache.SHARED.size();
    long bytes = PictureCache.SHARED.bytes();
    for (int i = 0; i < 100 && PictureCache.SHARED.size() == shown; i++) {
      System.gc();
      Thread.sleep(10);
      PictureCache.SHARED.drain();
    }
    assertThat(PictureCache.SHARED.size())
        .as("freed once the picture is unreachable")
        .isLessThan(shown);
    assertThat(PictureCache.SHARED.bytes()).isLessThanOrEqualTo(bytes - 16 * 16 * 4);
    long decodes = PictureCache.SHARED.decodes();
    PictureCache.SHARED.get(held);
    assertThat(PictureCache.SHARED.decodes())
        .as("a picture still held stays decoded")
        .isEqualTo(decodes);
  }

  private static void showOnce(byte[] bytes) throws IOException {
    snapshot(
        Layout.measure(
            UI.column(UI.picture(Image.of(bytes).orElseThrow())), Size.of(20, 20), TEXT));
  }

  @Example
  void theCacheIsBoundedAndDropsTheLeastRecentlyDrawnFirst() throws IOException {
    var cache = new PictureCache();
    var images = new ArrayList<Image>();
    for (int i = 0; i < PictureCache.MAX_ENTRIES + 6; i++) {
      images.add(Image.of(solid(Image.Format.PNG, 2, 2, i)).orElseThrow());
      assertThat(cache.get(images.getLast())).isPresent();
    }
    assertThat(cache.size()).isEqualTo(PictureCache.MAX_ENTRIES);
    assertThat(cache.bytes()).isEqualTo(PictureCache.MAX_ENTRIES * 2L * 2 * 4);
    long decodes = cache.decodes();
    cache.get(images.getLast());
    assertThat(cache.decodes()).as("the newest is kept").isEqualTo(decodes);
    cache.get(images.getFirst());
    assertThat(cache.decodes())
        .as("the oldest was dropped, so it is decoded again")
        .isEqualTo(decodes + 1);
    cache.clear();
    assertThat(cache.size()).isZero();
    assertThat(cache.bytes()).isZero();
  }

  @Example
  void aPictureShowsInTheTreeDump() throws IOException {
    var image = Image.of(solid(Image.Format.GIF, 5, 3, RED)).orElseThrow();
    var dump =
        TreeDump.of(
            Layout.measure(
                UI.column(UI.picture(image).fit(Node.Picture.Fit.SCALE_DOWN)),
                Size.of(50, 50),
                TEXT));
    assertThat(dump).contains("picture gif 5x3 fit=scale-down [0,0 50x3]");
  }
}
