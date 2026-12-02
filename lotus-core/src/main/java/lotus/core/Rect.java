package lotus.core;

import lotus.api.Insets;

/**
 * An axis-aligned rectangle in logical pixels.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param x      the left edge, finite
 * @param y      the top edge, finite
 * @param width  the width, finite and {@code >= 0}
 * @param height the height, finite and {@code >= 0}
 */
public record Rect(float x, float y, float width, float height) {

    /**
     * @throws IllegalArgumentException if a value is NaN or infinite, or a side is negative
     */
    public Rect {
        x = Geometry.finite("x", x);
        y = Geometry.finite("y", y);
        width = Geometry.nonNegative("width", width);
        height = Geometry.nonNegative("height", height);
    }

    /** A rectangle at the origin with {@code size}. */
    public static Rect of(Size size) {
        return new Rect(0, 0, size.width(), size.height());
    }

    /** The right edge. */
    public float right() {
        return x + width;
    }

    /** The bottom edge. */
    public float bottom() {
        return y + height;
    }

    /** The centre point. */
    public Point center() {
        return new Point(x + width / 2, y + height / 2);
    }

    /** {@code true} if {@code p} is inside; the left and top edges are inside, the right and bottom are not. */
    public boolean contains(Point p) {
        return p.x() >= x && p.x() < right() && p.y() >= y && p.y() < bottom();
    }

    /** This rectangle shrunk by {@code insets}, never below zero size. */
    public Rect inset(Insets insets) {
        return new Rect(x + insets.left(), y + insets.top(),
                Math.max(0, width - insets.horizontal()), Math.max(0, height - insets.vertical()));
    }
}
