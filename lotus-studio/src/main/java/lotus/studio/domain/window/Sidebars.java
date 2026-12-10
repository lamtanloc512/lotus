package lotus.studio.domain.window;

import java.util.OptionalInt;

/**
 * The sidebar's width as its splitter drags it. Pure functions.
 *
 * <p>Laws ({@code SidebarsLawsTest}): a width {@link #fit} gives is within the least and the most
 * it is given, or there is none and the sidebar closes, which happens only for a drag well below
 * the least; {@link #most} is never below the least; {@link #clamp} is within {@link #MIN} and
 * {@link #MAX} and leaves a width already there as it is.
 */
public final class Sidebars {

  private Sidebars() {}

  /** The narrowest sidebar. */
  public static final int MIN = 140;

  /** The widest sidebar. */
  public static final int MAX = 520;

  /** The sidebar's width until the user drags it. */
  public static final int WIDTH = 260;

  /** Dragged narrower than this share of {@link #MIN}, the sidebar closes. */
  public static final float CLOSE_BELOW = 0.6f;

  /** {@code width} kept within {@link #MIN} and {@link #MAX}. */
  public static int clamp(int width) {
    return Math.clamp(width, MIN, MAX);
  }

  /**
   * The widest the sidebar may be dragged in a row {@code row} wide when the others in it need
   * {@code others}: {@code max} where the row is wide, less where it is small, never below {@code
   * min}. A row of no known width ({@code row <= 0}) leaves {@code max}.
   */
  public static int most(int max, int min, float row, float others) {
    return row <= 0 ? max : Math.clamp((long) Math.floor(row - others), min, Math.max(min, max));
  }

  /**
   * The width the sidebar takes when a drag asks for {@code wanted}: between {@code min} and {@code
   * max}, or none (it closes) when the drag goes well below {@code min}. In between it holds at
   * {@code min}, so it snaps shut rather than shrinking to nothing, and opens again if the same
   * drag comes back.
   */
  public static OptionalInt fit(float wanted, int min, int max) {
    return wanted < min * CLOSE_BELOW
        ? OptionalInt.empty()
        : OptionalInt.of(Math.clamp(Math.round(wanted), min, max));
  }
}
