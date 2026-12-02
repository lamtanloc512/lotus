package lotus.api;

import java.util.Objects;

/**
 * A soft shadow behind a box, as in CSS {@code box-shadow}: offset by ({@code x}, {@code y}), grown by
 * {@code spread}, blurred by {@code blur}. It takes no layout space.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param x      horizontal offset in logical pixels
 * @param y      vertical offset in logical pixels
 * @param blur   blur radius in logical pixels, {@code >= 0}
 * @param spread how far the shadow grows ({@code > 0}) or shrinks ({@code < 0}) before blurring
 * @param color  the shadow colour, usually translucent
 */
public record Shadow(float x, float y, float blur, float spread, Color color) {

    /**
     * @throws IllegalArgumentException if a value is NaN or infinite, or {@code blur} is negative
     */
    public Shadow {
        x = finite("x", x);
        y = finite("y", y);
        spread = finite("spread", spread);
        if (!Float.isFinite(blur) || blur < 0) {
            throw new IllegalArgumentException("shadow blur must be finite and >= 0, got " + blur);
        }
        blur = blur == 0f ? 0f : blur;
        Objects.requireNonNull(color, "color");
    }

    /** A shadow {@code y} pixels down, blurred by {@code blur}, in {@code color}. */
    public static Shadow of(float y, float blur, Color color) {
        return new Shadow(0, y, blur, 0, color);
    }

    private static float finite(String name, float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException("shadow " + name + " must be finite, got " + value);
        }
        return value == 0f ? 0f : value;
    }
}
