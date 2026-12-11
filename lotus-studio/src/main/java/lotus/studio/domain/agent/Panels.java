package lotus.studio.domain.agent;

/**
 * The two right-hand panels: their widths, each as its splitter last left it, the Agent view's
 * session overview and the Editor view's sessions beside the editor, and what the latter shows, the
 * conversation or the overview. Each view keeps its own width, so dragging one never moves the
 * other. Value type.
 *
 * <p>Laws ({@code PanelsLawsTest}): both widths are within {@link #MIN} and {@link #MAX}, whatever
 * they are made with; setting a width already in range gives it back; setting one leaves the other
 * as it was, and what the Editor view's panel shows.
 *
 * @param right the Agent view's overview width
 * @param beside the Editor view's panel width
 * @param overview whether the Editor view's panel shows the session's overview, not its
 *     conversation
 */
public record Panels(int right, int beside, boolean overview) {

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

  /** Both widths, the Editor view's panel showing the conversation. */
  public Panels(int right, int beside) {
    this(right, beside, false);
  }

  /** With the Editor view's panel showing the overview ({@code shown}) or the conversation. */
  public Panels overview(boolean shown) {
    return shown == overview ? this : new Panels(right, beside, shown);
  }

  /** {@code width} kept within {@link #MIN} and {@link #MAX}. */
  public static int clamp(int width) {
    return Math.clamp(width, MIN, MAX);
  }

  /** With the Agent view's overview {@code width} wide. */
  public Panels right(int width) {
    return clamp(width) == right ? this : new Panels(width, beside, overview);
  }

  /** With the Editor view's conversation {@code width} wide. */
  public Panels beside(int width) {
    return clamp(width) == beside ? this : new Panels(right, width, overview);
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
