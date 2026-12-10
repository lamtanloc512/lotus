package lotus.parity;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;

/**
 * One app's window at one moment: its picture at {@link #SCALE}, its tree as placed on screen (the
 * finders read it) and that tree as text.
 */
record Shot(BufferedImage image, LayoutBox<?> root, String dump, byte[] png) {

  /** Pixels per point in every picture. */
  static final float SCALE = 2;

  /** {@code app} as it stands, drawn with {@code text} on {@code options}' colours. */
  static Shot of(Headless<?, ?> app, SkiaText text, RenderOptions options) {
    var png = Snapshot.png(app.overlay(), text, options);
    try {
      return new Shot(
          ImageIO.read(new ByteArrayInputStream(png)), app.measured().root(), app.dump(), png);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
