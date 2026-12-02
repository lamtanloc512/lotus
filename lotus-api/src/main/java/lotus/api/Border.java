package lotus.api;

import java.util.Objects;

/**
 * A line around a box, drawn inside its bounds. It takes no layout space: add padding if content must
 * clear it.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param width the line width in logical pixels, finite and {@code >= 0}
 * @param color the line colour
 */
public record Border(float width, Color color) {

    /**
     * @throws IllegalArgumentException if {@code width} is negative, NaN or infinite
     */
    public Border {
        if (!Float.isFinite(width) || width < 0) {
            throw new IllegalArgumentException("border width must be finite and >= 0, got " + width);
        }
        width = width == 0f ? 0f : width;
        Objects.requireNonNull(color, "color");
    }

    /** A border of {@code width} in {@code color}. */
    public static Border of(float width, Color color) {
        return new Border(width, color);
    }
}
