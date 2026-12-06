package lotus.core;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The result of the layout phase: a tree placed in a viewport. Only {@link Layout#measure} creates one,
 * so phases that need positions ({@link HitTest}, {@link TreeDump}, painting) cannot run before layout.
 *
 * <p>A frame on screen is the laid-out tree with the {@link Offsets} of its scrolling boxes ({@link Scrolling#place}):
 * the same root, a different number. Where a box stands on screen is {@link #screen}; its {@link LayoutBox#bounds} are
 * where it was laid out.
 *
 * <p>Value type: immutable and thread-safe if its messages are. It remembers what the runtime works out from it
 * again and again (its scrolling boxes, the frame for the last offsets asked for, its {@link Index}), and what
 * laying it out found, which the next layout takes over for the nodes it shares; those are pure functions of the
 * tree, so remembering them changes no answer. A frame shares them with its laid-out tree.
 *
 * @param <M> the message type
 */
public final class Measured<M> {

    private final Size viewport;
    private final LayoutBox<M> root;
    /** The tree as laid out: this one, or the one these offsets scroll. */
    private final Measured<M> laidOut;
    private final Offsets offsets;
    /** Worked out from the tree once, when first asked: every step of the runtime asks for them, several times. */
    private volatile Map<NodeId, LayoutBox<M>> scrolling;
    /** The frame last made for some offsets, with them: a step and its frame ask for it several times. */
    private volatile Shifted<M> shifted;
    /** What every step looks for in the tree, found in one walk when first asked. */
    private volatile Index<M> index;
    /** How often the cycles that show in this frame change, worked out when first asked. */
    private volatile double[] cycling;

    private record Shifted<M>(Map<NodeId, Float> offsets, Measured<M> tree) {
    }

    /** What the layout run that made this tree found, for the next run; {@code null} for a tree made otherwise. */
    private final Layout.Answers<M> answers;

    Measured(Size viewport, LayoutBox<M> root) {
        this(viewport, root, null);
    }

    /** The windowed columns, as laid out. */
    private final List<Windows.Placed> windows;

    Measured(Size viewport, LayoutBox<M> root, Layout.Answers<M> answers) {
        this(viewport, root, answers, List.of());
    }

    Measured(Size viewport, LayoutBox<M> root, Layout.Answers<M> answers, List<Windows.Placed> windows) {
        this.viewport = Objects.requireNonNull(viewport, "viewport");
        this.root = Objects.requireNonNull(root, "root");
        this.answers = answers;
        this.windows = List.copyOf(windows);
        this.laidOut = this;
        this.offsets = Offsets.NONE;
    }

    private Measured(Measured<M> laidOut, Offsets offsets) {
        this.viewport = laidOut.viewport;
        this.root = laidOut.root;
        this.answers = laidOut.answers;
        this.windows = laidOut.windows;
        this.laidOut = laidOut;
        this.offsets = offsets;
    }

    /** The offsets of this frame's scrolling boxes; {@link Offsets#NONE} for a tree as laid out. */
    public Offsets offsets() {
        return offsets;
    }

    /** The tree as laid out, without offsets: this one when it has none. */
    public Measured<M> laidOut() {
        return laidOut;
    }

    /** Where {@code path.get(i)} (a path from this tree's root) stands on screen. */
    public Rect screen(List<? extends LayoutBox<M>> path, int i) {
        return offsets.screen(path, i);
    }

    /** Where {@code target}'s box stands on screen. */
    public Rect screen(FocusTree.Target<M> target) {
        return offsets.screen(target.path(), target.path().size() - 1);
    }

    /** The windowed columns ({@link lotus.api.Style#windowed}) as laid out, in tree order. */
    public List<Windows.Placed> windows() {
        return windows;
    }

    /**
     * Whether every windowed column would give the same children boxes laid out for {@code windows}: when not, the
     * tree is laid out again ({@link Loop#window}).
     */
    public boolean covers(Windows windows) {
        for (var w : this.windows) {
            if (!w.covers(windows)) {
                return false;
            }
        }
        return true;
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
        if (laidOut != this) {
            return laidOut.scrolling(collect);
        }
        var known = scrolling;
        if (known == null) {
            known = Collections.unmodifiableMap(collect.get());
            scrolling = known;
        }
        return known;
    }

    /** The tree's {@link Index}, built the first time. A pure function of the tree. */
    Index<M> index() {
        if (laidOut != this) {
            return laidOut.index();
        }
        var known = index;
        if (known == null) {
            known = Index.of(root);
            index = known;
        }
        return known;
    }

    /**
     * The distinct steps, in seconds and ascending, of the cycles that show in this frame ({@code Stage.step}), by
     * {@code visible} the first time; none when the tree holds no cycle. The caller does not change the array.
     */
    double[] cycling(java.util.function.Supplier<double[]> visible) {
        if (!index().cycles()) {
            return NO_STEPS;
        }
        var known = cycling;
        if (known == null) {
            known = visible.get();
            cycling = known;
        }
        return known;
    }

    private static final double[] NO_STEPS = {};

    /** This tree on screen with {@code offsets} ({@link Scrolling#place}): the last frame made when they are the same. */
    Measured<M> shifted(Map<NodeId, Float> offsets, Supplier<Offsets> place) {
        if (laidOut != this) {
            return laidOut.shifted(offsets, place);
        }
        var last = shifted;
        if (last != null && last.offsets().equals(offsets)) {
            return last.tree();
        }
        var made = place.get();
        var tree = made.isEmpty() ? this : new Measured<>(this, made);
        shifted = new Shifted<>(Map.copyOf(offsets), tree);
        return tree;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Measured<?> m && viewport.equals(m.viewport) && root.equals(m.root)
                && offsets.equals(m.offsets);
    }

    @Override
    public int hashCode() {
        return Objects.hash(viewport, root, offsets);
    }

    @Override
    public String toString() {
        return "Measured[viewport=" + viewport + "]";
    }
}
