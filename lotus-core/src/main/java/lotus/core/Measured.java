package lotus.core;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The result of the layout phase: a tree placed in a viewport. Only {@link Layout#measure} creates one,
 * so phases that need positions ({@link HitTest}, {@link TreeDump}, painting) cannot run before layout.
 *
 * <p>Value type: immutable and thread-safe if its messages are. It remembers what the runtime works out from it
 * again and again (its scrolling boxes, the tree scrolled by the last offsets asked for, its {@link Index}), and what
 * laying it out found, which the next layout takes over for the nodes it shares; those are pure functions of the
 * tree, so remembering them changes no answer.
 *
 * @param <M> the message type
 */
public final class Measured<M> {

    private final Size viewport;
    private final LayoutBox<M> root;
    /** Worked out from the tree once, when first asked: every step of the runtime asks for them, several times. */
    private volatile Map<NodeId, LayoutBox<M>> scrolling;
    /** The tree last scrolled by some offsets, with them: a step and its frame ask for it several times. */
    private volatile Shifted<M> shifted;
    /** What every step looks for in the tree, found in one walk when first asked. */
    private volatile Index<M> index;

    private record Shifted<M>(Map<NodeId, Float> offsets, Measured<M> tree) {
    }

    /** What the layout run that made this tree found, for the next run; {@code null} for a tree made otherwise. */
    private final Layout.Answers<M> answers;

    Measured(Size viewport, LayoutBox<M> root) {
        this(viewport, root, null);
    }

    Measured(Size viewport, LayoutBox<M> root, Layout.Answers<M> answers) {
        this.viewport = Objects.requireNonNull(viewport, "viewport");
        this.root = Objects.requireNonNull(root, "root");
        this.answers = answers;
    }

    /** What laying this tree out found, or {@code null}. */
    Layout.Answers<M> answers() {
        return answers;
    }

    /** The viewport the tree was laid out in. */
    public Size viewport() {
        return viewport;
    }

    /** The placed root; its bounds are the whole viewport. */
    public LayoutBox<M> root() {
        return root;
    }

    /** {@link Scrolling#boxes}, worked out by {@code collect} the first time. A pure function of the tree. */
    Map<NodeId, LayoutBox<M>> scrolling(Supplier<Map<NodeId, LayoutBox<M>>> collect) {
        var known = scrolling;
        if (known == null) {
            known = Collections.unmodifiableMap(collect.get());
            scrolling = known;
        }
        return known;
    }

    /** The tree's {@link Index}, built the first time. A pure function of the tree. */
    Index<M> index() {
        var known = index;
        if (known == null) {
            known = Index.of(root);
            index = known;
        }
        return known;
    }

    /** {@link Scrolling#apply} for {@code offsets}, by {@code shift} unless the offsets are those of the last call. */
    Measured<M> shifted(Map<NodeId, Float> offsets, Supplier<Measured<M>> shift) {
        var last = shifted;
        if (last != null && last.offsets().equals(offsets)) {
            return last.tree();
        }
        var tree = shift.get();
        shifted = new Shifted<>(Map.copyOf(offsets), tree);
        return tree;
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
