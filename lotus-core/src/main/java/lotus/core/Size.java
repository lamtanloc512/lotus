package lotus.core;

/**
 * A width and height in logical pixels.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param width  the width, finite and {@code >= 0}
 * @param height the height, finite and {@code >= 0}
 */
public record Size(float width, float height) {

    /** No area. */
    public static final Size ZERO = new Size(0, 0);

    /**
     * @throws IllegalArgumentException if a side is negative, NaN or infinite
     */
    public Size {
        width = Geometry.nonNegative("width", width);
        height = Geometry.nonNegative("height", height);
    }

    /** A size of {@code width} by {@code height}. */
    public static Size of(float width, float height) {
        return new Size(width, height);
    }
}
