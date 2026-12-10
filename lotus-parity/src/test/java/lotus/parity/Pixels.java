package lotus.parity;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import javax.imageio.ImageIO;
import lotus.core.Rect;

/**
 * One region of Lotuspad's picture beside the same region of Studio's, compared pixel by pixel: the
 * two crops, how many pixels differ and the pictures that show where. A pixel differs when it does
 * not lie between the darkest and lightest pixels at and next to its place in the other crop (give
 * or take {@link #TOLERANCE} in a channel), either way round, with the crops shifted by up to a
 * pixel as fits best: a text drawn at another fraction of a pixel antialiases otherwise and is
 * still the same text. The crops' outer pixel is left out: a region's edge falls inside a pixel,
 * which blends it with whatever lies around. A region matches when its sizes agree within a pixel
 * and at most {@link #ALLOWED} of its pixels differ.
 */
final class Pixels {

  /** How far past its neighbours' range a channel may go and still be the same. */
  static final int TOLERANCE = 4;

  /** The share of a region's pixels that may differ in a match. */
  static final double ALLOWED = 0.003;

  private Pixels() {}

  /** What comparing one region found. */
  record Verdict(Outcome outcome, String detail) {}

  /** How a region compares. */
  enum Outcome {
    MATCH,
    DIFFERS,
    MISSING_IN_STUDIO,
    MISSING_IN_PAD;

    /** As the report writes it. */
    String label() {
      return name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }
  }

  /**
   * Compares {@code pad} within {@code padArea} and {@code studio} within {@code studioArea}, both
   * pictures drawn at {@code scale}, and writes under {@code out} {@code <name>-side.png}
   * (Lotuspad's crop, Studio's, and where they differ) and {@code <name>-diff.png} (the overlap in
   * grey, the differing pixels red).
   */
  static Verdict compare(
      String name,
      BufferedImage pad,
      Optional<Rect> padArea,
      BufferedImage studio,
      Optional<Rect> studioArea,
      float scale,
      Path out)
      throws IOException {
    if (padArea.isEmpty() && studioArea.isEmpty()) {
      return new Verdict(Outcome.MISSING_IN_PAD, "neither app draws it");
    }
    if (studioArea.isEmpty()) {
      var a = crop(pad, padArea.get(), scale);
      write(out, name, a, blank(a.getWidth(), a.getHeight()), null);
      return new Verdict(Outcome.MISSING_IN_STUDIO, size(padArea.get()) + " in Lotuspad");
    }
    if (padArea.isEmpty()) {
      var b = crop(studio, studioArea.get(), scale);
      write(out, name, blank(b.getWidth(), b.getHeight()), b, null);
      return new Verdict(Outcome.MISSING_IN_PAD, size(studioArea.get()) + " in Studio");
    }
    var a = crop(pad, padArea.get(), scale);
    var b = crop(studio, studioArea.get(), scale);
    int w = Math.min(a.getWidth(), b.getWidth());
    int h = Math.min(a.getHeight(), b.getHeight());
    var pa = a.getRGB(0, 0, a.getWidth(), a.getHeight(), null, 0, a.getWidth());
    var pb = b.getRGB(0, 0, b.getWidth(), b.getHeight(), null, 0, b.getWidth());
    boolean[] best = null;
    long differing = Long.MAX_VALUE;
    for (int dy = -1; dy <= 1; dy++) {
      for (int dx = -1; dx <= 1; dx++) {
        var marks = new boolean[w * h];
        long count = 0;
        for (int y = 1; y < h - 1; y++) {
          for (int x = 1; x < w - 1; x++) {
            if (!near(
                    pa,
                    a.getWidth(),
                    a.getHeight(),
                    x,
                    y,
                    pb,
                    b.getWidth(),
                    b.getHeight(),
                    x + dx,
                    y + dy)
                || !near(
                    pb,
                    b.getWidth(),
                    b.getHeight(),
                    x + dx,
                    y + dy,
                    pa,
                    a.getWidth(),
                    a.getHeight(),
                    x,
                    y)) {
              marks[y * w + x] = true;
              count++;
            }
          }
        }
        if (count < differing) {
          differing = count;
          best = marks;
        }
      }
    }
    var diff = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        int g = gray(pa[y * a.getWidth() + x]);
        diff.setRGB(x, y, best[y * w + x] ? 0xFFFF0033 : 0xFF000000 | (g << 16) | (g << 8) | g);
      }
    }
    boolean sameSize =
        Math.abs(a.getWidth() - b.getWidth()) <= scale
            && Math.abs(a.getHeight() - b.getHeight()) <= scale;
    long area = Math.max(1L, (long) w * h);
    double share = (double) differing / area;
    write(out, name, a, b, diff);
    var detail = new StringBuilder();
    if (!sameSize) {
      detail
          .append("size ")
          .append(size(padArea.get()))
          .append(" in Lotuspad, ")
          .append(size(studioArea.get()))
          .append(" in Studio; ");
    }
    detail.append(String.format(Locale.ROOT, "%.2f%% of the overlap differs", share * 100));
    boolean match = sameSize && share <= ALLOWED;
    return new Verdict(match ? Outcome.MATCH : Outcome.DIFFERS, detail.toString());
  }

  private static String size(Rect r) {
    return String.format(Locale.ROOT, "%.0fx%.0f", r.width(), r.height());
  }

  private static BufferedImage crop(BufferedImage image, Rect r, float scale) {
    int x = clamp(Math.round(r.x() * scale), image.getWidth() - 1);
    int y = clamp(Math.round(r.y() * scale), image.getHeight() - 1);
    int w = Math.max(1, Math.min(Math.round(r.width() * scale), image.getWidth() - x));
    int h = Math.max(1, Math.min(Math.round(r.height() * scale), image.getHeight() - y));
    var copy = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
    copy.getGraphics().drawImage(image.getSubimage(x, y, w, h), 0, 0, null);
    return copy;
  }

  private static int clamp(int v, int max) {
    return Math.max(0, Math.min(v, max));
  }

  /**
   * Whether the pixel of {@code p} at {@code x, y} lies, channel by channel, between the darkest
   * and lightest of {@code q}'s pixels at {@code qx, qy} and next to it, give or take {@link
   * #TOLERANCE} plus a quarter of that range: a pixel of an edge drawn a fraction of a pixel away
   * blends its neighbours, while a flat ground must keep its colour. A pixel outside {@code p} is
   * near anything.
   */
  private static boolean near(
      int[] p, int pw, int ph, int x, int y, int[] q, int qw, int qh, int qx, int qy) {
    if (x < 0 || y < 0 || x >= pw || y >= ph) {
      return true;
    }
    int c = p[y * pw + x];
    for (int shift = 0; shift <= 16; shift += 8) {
      int v = (c >> shift) & 0xFF;
      int lo = 255;
      int hi = 0;
      for (int j = Math.max(0, qy - 1); j <= Math.min(qh - 1, qy + 1); j++) {
        for (int i = Math.max(0, qx - 1); i <= Math.min(qw - 1, qx + 1); i++) {
          int u = (q[j * qw + i] >> shift) & 0xFF;
          lo = Math.min(lo, u);
          hi = Math.max(hi, u);
        }
      }
      int slack = TOLERANCE + (hi - lo) / 4;
      if (lo > hi || v < lo - slack || v > hi + slack) {
        return false;
      }
    }
    return true;
  }

  private static int gray(int p) {
    int g = (((p >> 16) & 0xFF) + ((p >> 8) & 0xFF) + (p & 0xFF)) / 3;
    return 160 + g * 95 / 255;
  }

  private static BufferedImage blank(int w, int h) {
    var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
    var g = image.createGraphics();
    g.setColor(new Color(0xFF, 0x00, 0x33, 0x30));
    g.fillRect(0, 0, w, h);
    g.dispose();
    return image;
  }

  /** Lotuspad's crop, Studio's crop and the difference, side by side on a neutral ground. */
  private static void write(
      Path out, String name, BufferedImage a, BufferedImage b, BufferedImage diff)
      throws IOException {
    int gap = 16;
    int w = a.getWidth() + gap + b.getWidth() + (diff == null ? 0 : gap + diff.getWidth());
    int h = Math.max(a.getHeight(), b.getHeight());
    var sheet = new BufferedImage(w + 2 * gap, h + 2 * gap, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g = sheet.createGraphics();
    g.setColor(new Color(0x80, 0x80, 0x80));
    g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
    int x = gap;
    g.drawImage(a, x, gap, null);
    x += a.getWidth() + gap;
    g.drawImage(b, x, gap, null);
    if (diff != null) {
      x += b.getWidth() + gap;
      g.drawImage(diff, x, gap, null);
    }
    g.dispose();
    Files.createDirectories(out);
    ImageIO.write(sheet, "png", out.resolve(name + "-side.png").toFile());
    if (diff != null) {
      ImageIO.write(diff, "png", out.resolve(name + "-diff.png").toFile());
    }
  }
}
