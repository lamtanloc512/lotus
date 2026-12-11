package lotus.studio.domain.agent;

/**
 * The widths of the two right-hand panels, each as its splitter last left it: the Agent view's
 * session overview and the Editor view's conversation beside the editor. Each view keeps its own,
 * so dragging one never moves the other. Value type.
 *
 * <p>Laws ({@code PanelsLawsTest}): both widths are within {@link #MIN} and {@link #MAX}, whatever
 * they are made with; setting a width already in range gives it back; setting one leaves the other
 * as it was.
 *
 * @param right the Agent view's overview width
 * @param beside the Editor view's conversation width
 */
public record Panels(int right, int beside) {

  /** The narrowest a right-hand panel is; dragged well below it, the panel closes. */
  public static final int MIN = 200;

  /** The widest a right-hand panel is, before the window's own width bounds it. */
  public static final int MAX = 1400;

  /** A right-hand panel's width until the user drags it. */
  public static final int WIDTH = 400;

  /** Both panels at their first width. */
  public static final Panels OPENING = new Panels(WIDTH, WIDTH);

  public Panels {
    right = clamp(right);
    beside = clamp(beside);
  }

  /** {@code width} kept within {@link #MIN} and {@link #MAX}. */
  public static int clamp(int width) {
    return Math.clamp(width, MIN, MAX);
  }

  /** With the Agent view's overview {@code width} wide. */
  public Panels right(int width) {
    return clamp(width) == right ? this : new Panels(width, beside);
  }

  /** With the Editor view's conversation {@code width} wide. */
  public Panels beside(int width) {
    return clamp(width) == beside ? this : new Panels(right, width);
  }

  /** The width of the panel the Agent view ({@code agentView}) or the Editor view shows. */
  public int of(boolean agentView) {
    return agentView ? right : beside;
  }

  /** With the panel of the Agent view ({@code agentView}) or the Editor view {@code width} wide. */
  public Panels of(boolean agentView, int width) {
    return agentView ? right(width) : beside(width);
  }
}
