package lotus.api;

/**
 * Where a menu or popover opens: a point (where a right click happened, or the top-left corner of the button
 * that was pressed) and the size of what was pressed, in logical pixels from the window's top-left corner,
 * with the window's size, so a menu near an edge can open the other way.
 *
 * <p>Value type: immutable.
 *
 * @param x       the point's distance from the window's left edge
 * @param y       the point's distance from the window's top edge
 * @param width   the window's width
 * @param height  the window's height
 * @param spanX   the width of what was pressed (0 for a point)
 * @param spanY   the height of what was pressed (0 for a point)
 */
public record Anchor(float x, float y, float width, float height, float spanX, float spanY) {

    /** A point, such as a right click. */
    public Anchor(float x, float y, float width, float height) {
        this(x, y, width, height, 0, 0);
    }

    /**
     * Where a box {@code w} by {@code h} opens: below what was pressed and aligned with its left edge if it
     * fits, else above it; moved left to fit the window; always {@code margin} inside the window's edges when
     * the window can hold it. A button's popover leaves a small gap.
     *
     * @return the box's left and top edges
     */
    public float[] place(float w, float h, float margin) {
        float gap = spanY > 0 ? 4 : 0;
        float below = y + spanY + gap;
        float above = y - gap - h;
        float top = below + h + margin <= height ? below : above >= margin ? above
                : Math.max(margin, Math.min(below, height - h - margin));
        float left = x + w + margin <= width ? Math.max(margin, x)
                : Math.max(margin, Math.min(spanX > 0 ? x + spanX - w : x - w, width - w - margin));
        top = Math.max(margin, Math.min(top, height - h - margin));
        return new float[] {left, top};
    }
}
