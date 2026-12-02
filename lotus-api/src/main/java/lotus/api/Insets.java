package lotus.api;

/**
 * Space on the four edges of a box, in logical pixels.
 *
 * <p>Edges are snapped to a 1/64 px grid and capped at {@link #MAX}. Both rules make {@link #combine}
 * exact: float addition of grid values below the cap never rounds, so the monoid laws hold bit for bit.
 *
 * <p>Monoid: {@link #ZERO} with {@link #combine} (per-edge sum, saturating at {@link #MAX}).
 * <ul>
 *   <li>Associativity: {@code a.combine(b).combine(c).equals(a.combine(b.combine(c)))}</li>
 *   <li>Identity: {@code ZERO.combine(a).equals(a) && a.combine(ZERO).equals(a)}</li>
 * </ul>
 *
 * <p>Value type: immutable and thread-safe.
 */
public record Insets(float top, float right, float bottom, float left) {

    /** The largest edge, in logical pixels. */
    public static final float MAX = 65_536f;
    /** No space on any edge; the identity of {@link #combine}. */
    public static final Insets ZERO = new Insets(0, 0, 0, 0);

    private static final float GRID = 64f;

    /**
     * Validates and snaps each edge to the 1/64 px grid, capped at {@link #MAX}.
     *
     * @throws IllegalArgumentException if an edge is negative, NaN or infinite
     */
    public Insets {
        top = edge("top", top);
        right = edge("right", right);
        bottom = edge("bottom", bottom);
        left = edge("left", left);
    }

    /** The same space on all four edges. */
    public static Insets all(float value) {
        return new Insets(value, value, value, value);
    }

    /** {@code vertical} on top and bottom, {@code horizontal} on left and right. */
    public static Insets symmetric(float vertical, float horizontal) {
        return new Insets(vertical, horizontal, vertical, horizontal);
    }

    /** Edges in CSS order: top, right, bottom, left. */
    public static Insets of(float top, float right, float bottom, float left) {
        return new Insets(top, right, bottom, left);
    }

    /** Per-edge sum, saturating at {@link #MAX}. */
    public Insets combine(Insets other) {
        return new Insets(top + other.top, right + other.right, bottom + other.bottom, left + other.left);
    }

    /** {@code left + right}. */
    public float horizontal() {
        return left + right;
    }

    /** {@code top + bottom}. */
    public float vertical() {
        return top + bottom;
    }

    private static float edge(String name, float value) {
        if (!Float.isFinite(value) || value < 0) {
            throw new IllegalArgumentException(name + " inset must be finite and >= 0, got " + value);
        }
        return Math.min(MAX, Math.round(value * GRID) / GRID);
    }
}
