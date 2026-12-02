package lotus.core;

/**
 * A position in logical pixels, relative to the window's top-left corner.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param x the horizontal position, finite
 * @param y the vertical position, finite
 */
public record Point(float x, float y) {

    /**
     * @throws IllegalArgumentException if a coordinate is NaN or infinite
     */
    public Point {
        x = Geometry.finite("x", x);
        y = Geometry.finite("y", y);
    }

    /** The point ({@code x}, {@code y}). */
    public static Point of(float x, float y) {
        return new Point(x, y);
    }
}
