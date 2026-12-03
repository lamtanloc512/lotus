package lotus.api;

import java.util.Objects;
import lotus.motion.Spring;

/**
 * Where a box is when it is not on screen: how it looks just before it {@linkplain Style#enter enters} and just
 * after it {@linkplain Style#exit leaves}, and the spring that carries it between there and its place. At its place
 * a box has its own opacity, no offset and its own size; off stage it is drawn at {@code opacity} times that,
 * moved by ({@code dx}, {@code dy}) and scaled by {@code scale} about its centre. Only the drawing moves: layout and
 * the pointer see the box at its place from the first frame, so a click on something still entering works at once.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param opacity how opaque it is off stage, 0 to 1 (0 is invisible)
 * @param dx      how far right of its place it is off stage, in logical pixels (negative: left)
 * @param dy      how far below its place it is off stage, in logical pixels (negative: above)
 * @param scale   its size off stage, as a multiple of its own (1: the same), greater than 0
 * @param spring  how it moves between off stage and its place
 */
public record Offstage(float opacity, float dx, float dy, float scale, Spring spring) {

    /**
     * @throws IllegalArgumentException if {@code opacity} is not between 0 and 1, an offset is not finite, or
     *                                  {@code scale} is not positive and finite
     */
    public Offstage {
        if (!(opacity >= 0 && opacity <= 1)) {
            throw new IllegalArgumentException("offstage opacity must be between 0 and 1, got " + opacity);
        }
        if (!Float.isFinite(dx) || !Float.isFinite(dy)) {
            throw new IllegalArgumentException("offstage offset must be finite, got " + dx + ", " + dy);
        }
        if (!Float.isFinite(scale) || scale <= 0) {
            throw new IllegalArgumentException("offstage scale must be finite and > 0, got " + scale);
        }
        Objects.requireNonNull(spring, "spring");
        dx = dx == 0f ? 0f : dx;
        dy = dy == 0f ? 0f : dy;
    }

    /** Transparent, at its place and size: a plain fade on {@code spring}. */
    public static Offstage fade(Spring spring) {
        return new Offstage(0, 0, 0, 1, spring);
    }

    /** This, moved by ({@code dx}, {@code dy}) off stage. */
    public Offstage shifted(float dx, float dy) {
        return new Offstage(opacity, dx, dy, scale, spring);
    }

    /** This, at {@code scale} times its size off stage. */
    public Offstage scaled(float scale) {
        return new Offstage(opacity, dx, dy, scale, spring);
    }

    /** This, at {@code opacity} off stage. */
    public Offstage opacity(float opacity) {
        return new Offstage(opacity, dx, dy, scale, spring);
    }
}
