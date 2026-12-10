package lotus.studio.domain.settings;

/**
 * How code editors show a file: wrapped or not, with the minimap, at which size, with the caret
 * line's blame. Value type.
 *
 * <p>Law: {@link #codeSize} is always within {@link #MIN_SIZE} and {@link #MAX_SIZE}.
 *
 * @param wrap long lines go on in rows below at the editor's width
 * @param minimap the miniature of the file at the editor's right
 * @param codeSize the size of code in editors, in points
 * @param blame who last changed the caret's line and when, faintly after it
 */
public record Viewing(boolean wrap, boolean minimap, int codeSize, boolean blame) {

  /** The smallest code size. */
  public static final int MIN_SIZE = 9;

  /** The largest code size. */
  public static final int MAX_SIZE = 32;

  /** No wrapping, the minimap shown, 13-point code, blame shown. */
  public static final Viewing DEFAULT = new Viewing(false, true, 13, true);

  public Viewing {
    codeSize = Math.clamp(codeSize, MIN_SIZE, MAX_SIZE);
  }

  public Viewing wrap(boolean on) {
    return new Viewing(on, minimap, codeSize, blame);
  }

  public Viewing minimap(boolean on) {
    return new Viewing(wrap, on, codeSize, blame);
  }

  public Viewing codeSize(int size) {
    return new Viewing(wrap, minimap, size, blame);
  }

  public Viewing blame(boolean on) {
    return new Viewing(wrap, minimap, codeSize, on);
  }

  /**
   * The code size after a zoom of {@code step}: one point larger for a positive step, one smaller
   * for a negative one, the default for zero; kept within the bounds.
   */
  public Viewing zoomed(int step) {
    return codeSize(step == 0 ? DEFAULT.codeSize : codeSize + Integer.signum(step));
  }
}
