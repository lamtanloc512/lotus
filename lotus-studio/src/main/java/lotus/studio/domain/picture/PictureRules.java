package lotus.studio.domain.picture;

import java.util.Locale;

/**
 * How a picture zooms: fitted to its room (never past its own size), or drawn at a scale of its own
 * size; a step goes through {@link #STEPS}, and from fitted a step goes to its own size. Pure
 * functions.
 *
 * <p>Laws ({@code PictureRulesTest}): a step in is larger and a step out smaller, but at the ends;
 * a step lands on a scale of {@link #STEPS}; a step out undoes a step in; a gesture never goes past
 * the last step, and at or below the fitted scale it fits.
 */
public final class PictureRules {

  private PictureRules() {}

  /** Fitted to its room: the scale of a picture just opened. */
  public static final float FIT = 0;

  /** The scales a step goes through, smallest first. */
  public static final float[] STEPS = {
    0.1f, 0.25f, 0.33f, 0.5f, 0.67f, 0.75f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f,
    5f, 8f
  };

  /** The scale a step from {@code scale} goes to: up for a positive {@code step}, else down. */
  public static float next(float scale, int step) {
    if (scale == FIT) {
      return 1;
    }
    if (step > 0) {
      for (var s : STEPS) {
        if (s > scale + 0.001f) {
          return s;
        }
      }
      return STEPS[STEPS.length - 1];
    }
    for (int i = STEPS.length - 1; i >= 0; i--) {
      if (STEPS[i] < scale - 0.001f) {
        return STEPS[i];
      }
    }
    return STEPS[0];
  }

  /**
   * The scale a gesture growing by {@code factor} from {@code from} goes to: {@link #FIT} at or
   * below {@code fitted}, else at most the last of {@link #STEPS}.
   */
  public static float magnified(float from, float factor, float fitted) {
    float to = Math.min(from * factor, STEPS[STEPS.length - 1]);
    return to <= fitted ? FIT : to;
  }

  /**
   * The scale that fits a {@code width} by {@code height} picture in a room it may not grow past.
   */
  public static float fitted(float width, float height, float roomWidth, float roomHeight) {
    return Math.max(STEPS[0], Math.min(1, Math.min(roomWidth / width, roomHeight / height)));
  }

  /** How {@code scale} is written: {@code Fit}, or a percentage. */
  public static String label(float scale) {
    return scale == FIT ? "Fit" : String.format(Locale.ROOT, "%d%%", Math.round(scale * 100));
  }

  /** A file's size as people read it: {@code 812 bytes}, {@code 4.2 KB}, {@code 31 MB}. */
  public static String size(long bytes) {
    if (bytes < 1024) {
      return bytes + (bytes == 1 ? " byte" : " bytes");
    }
    var units = new String[] {"KB", "MB", "GB", "TB"};
    double value = bytes;
    int unit = -1;
    while (value >= 1024 && unit < units.length - 1) {
      value /= 1024;
      unit++;
    }
    return String.format(Locale.ROOT, value < 10 ? "%.1f %s" : "%.0f %s", value, units[unit]);
  }
}
