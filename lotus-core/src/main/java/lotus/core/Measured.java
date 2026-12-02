package lotus.core;

import java.util.Objects;

/**
 * The result of the layout phase: a tree placed in a viewport. Only {@link Layout#measure} creates one,
 * so phases that need positions ({@link HitTest}, {@link TreeDump}, painting) cannot run before layout.
 *
 * <p>Value type: immutable and thread-safe if its messages are.
 *
 * @param <M> the message type
 */
public final class Measured<M> {

    private final Size viewport;
    private final LayoutBox<M> root;

    Measured(Size viewport, LayoutBox<M> root) {
        this.viewport = Objects.requireNonNull(viewport, "viewport");
        this.root = Objects.requireNonNull(root, "root");
    }

    /** The viewport the tree was laid out in. */
    public Size viewport() {
        return viewport;
    }

    /** The placed root; its bounds are the whole viewport. */
    public LayoutBox<M> root() {
        return root;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Measured<?> m && viewport.equals(m.viewport) && root.equals(m.root);
    }

    @Override
    public int hashCode() {
        return Objects.hash(viewport, root);
    }

    @Override
    public String toString() {
        return "Measured[viewport=" + viewport + "]";
    }
}
