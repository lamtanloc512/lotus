package lotus.api;

/**
 * The shape of the mouse pointer over a box, like CSS {@code cursor}. Set with {@link
 * Style#cursor}; inherited by what lies inside the box. A value: the host maps each shape to its
 * system pointer.
 *
 * <p>Without a style, the runtime shows {@link #TEXT} over text inputs and over an editor's text, a
 * resize shape over a box that is dragged ({@link Handler.OnDrag}), {@link #MOVE} over one that is
 * also pressed (moved to another place) and {@link #ARROW} elsewhere, buttons included, as macOS
 * does. A pointing {@link #HAND} is for what opens something else, like a link.
 */
public enum Cursor {
  /** The default pointer. */
  ARROW,
  /** The I-beam: over text that can be selected or edited. */
  TEXT,
  /** The pointing hand: over a link. */
  HAND,
  /** Left and right arrows: over a splitter between columns. */
  RESIZE_COLUMN,
  /** Up and down arrows: over a splitter between rows. */
  RESIZE_ROW,
  /** Over what takes no input now. */
  NOT_ALLOWED,
  /** A cross: for picking a point. */
  CROSSHAIR,
  /** While the program works and the pointer cannot do anything useful. */
  WAIT,
  /** A closed hand: while something is dragged to another place, as a tab is (ADR 0137). */
  MOVE
}
