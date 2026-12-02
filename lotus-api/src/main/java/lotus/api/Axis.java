package lotus.api;

/** The main axis of a {@link Node.Box}: the direction its children are laid out in. */
public enum Axis {
    /** Children left to right. */
    ROW,
    /** Children top to bottom. */
    COLUMN,
    /**
     * Children on top of each other in the same rectangle, later ones over earlier ones: a dialog over the
     * page, a badge over an icon. Each child fills the box when its alignment stretches, else takes its own
     * size and sits where {@code align} puts it on both axes. Presses go to the topmost child under the
     * pointer, so a full-size layer blocks what is under it.
     */
    STACK
}
