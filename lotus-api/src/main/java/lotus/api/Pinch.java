package lotus.api;

/**
 * A zoom gesture over a box: a trackpad pinch, or the wheel turned with the platform's command key held. What is
 * under ({@code x}, {@code y}) should grow by {@code factor}: more than 1 is larger, less than 1 smaller.
 *
 * @param factor how much larger, positive
 * @param x      the pointer, from the box's left
 * @param y      the pointer, from the box's top
 * @param width  the box's width
 * @param height the box's height
 */
public record Pinch(float factor, float x, float y, float width, float height) {
    public Pinch {
        if (!(factor > 0) || !Float.isFinite(factor)) {
            throw new IllegalArgumentException("factor must be positive: " + factor);
        }
    }
}
