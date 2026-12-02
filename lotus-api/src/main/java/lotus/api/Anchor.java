package lotus.api;

/**
 * Where a menu opens: the point that was clicked, in logical pixels from the window's top-left corner, and
 * the window's size, so a menu near an edge can open the other way.
 *
 * <p>Value type: immutable.
 *
 * @param x      the point's distance from the window's left edge
 * @param y      the point's distance from the window's top edge
 * @param width  the window's width
 * @param height the window's height
 */
public record Anchor(float x, float y, float width, float height) {

    /**
     * Where a box {@code w} by {@code h} opens at this point: right of and below it if it fits, else moved
     * left or up, keeping {@code margin} from the window's edges.
     *
     * @return the box's left and top edges
     */
    public float[] place(float w, float h, float margin) {
        float left = x + w + margin <= width ? Math.max(margin, x) : Math.max(margin, Math.min(x - w, width - w - margin));
        float top = y + h + margin <= height ? Math.max(margin, y) : Math.max(margin, Math.min(y - h, height - h - margin));
        return new float[] {left, top};
    }
}
