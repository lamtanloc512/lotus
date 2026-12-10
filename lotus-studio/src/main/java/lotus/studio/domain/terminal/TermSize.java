package lotus.studio.domain.terminal;

/**
 * A terminal's size in cells. Value type.
 *
 * @param columns cells across, at least 1
 * @param rows cells down, at least 1
 */
public record TermSize(int columns, int rows) {

  /** A terminal's size until its grid is laid out. */
  public static final TermSize FIRST = new TermSize(80, 24);

  public TermSize {
    if (columns < 1 || rows < 1) {
      throw new IllegalArgumentException("a terminal of " + columns + " by " + rows);
    }
  }
}
