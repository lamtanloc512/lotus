package lotus.core.vt;

/**
 * Where the cursor is, and how it should look. {@code row} and {@code col} are always inside the
 * grid. {@code pendingWrap} is the VT100 "last column" state: the cursor is drawn on the last
 * column, and the next printed character first wraps to the next line. A value.
 */
public record Cursor(
    int row, int col, boolean pendingWrap, boolean visible, Shape shape, boolean blink) {

  /** The cursor's form, set by DECSCUSR. */
  public enum Shape {
    BLOCK,
    UNDERLINE,
    BAR
  }
}
