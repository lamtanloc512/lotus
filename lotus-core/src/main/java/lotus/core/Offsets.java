package lotus.core;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * How far each scrolling box of one laid-out tree has scrolled: the frame keeps the tree as laid out and these
 * offsets, and moves a scrolling box's content by them where it is drawn, hit or measured on screen. A wheel step
 * then changes a number, not a tree.
 *
 * <p>An offset {@code o} moves a box's content up (or left, sideways) by {@code o}: a box inside it stands on screen
 * at its laid-out place minus the offsets of every scrolling box around it.
 *
 * <p>Value type: immutable. Two offsets are equal when they hold the same non-zero offsets by {@link NodeId}; boxes
 * are looked up by identity, so the offsets belong to the tree they were made for ({@link Scrolling#place}).
 */
public final class Offsets {

    /** No box scrolled. */
    public static final Offsets NONE = new Offsets(Map.of(), new IdentityHashMap<>());

    private final Map<NodeId, Float> byId;
    private final IdentityHashMap<LayoutBox<?>, float[]> byBox;

    private Offsets(Map<NodeId, Float> byId, IdentityHashMap<LayoutBox<?>, float[]> byBox) {
        this.byId = byId;
        this.byBox = byBox;
    }

    /**
     * The offsets of {@code boxes} (the scrolling boxes of one tree, by id) as {@code offsets} gives them, with a
     * sideways offset under {@link Scrolling#across} of its box's id; a missing id is 0.
     */
    static <M> Offsets of(Map<NodeId, LayoutBox<M>> boxes, Map<NodeId, Float> offsets) {
        Objects.requireNonNull(offsets, "offsets");
        var byId = new java.util.HashMap<NodeId, Float>();
        var byBox = new IdentityHashMap<LayoutBox<?>, float[]>();
        boxes.forEach((id, box) -> {
            float y = valueOf(offsets.get(id));
            float x = Scrolling.sideways(box) ? valueOf(offsets.get(Scrolling.across(id))) : 0;
            if (x != 0 || y != 0) {
                byBox.put(box, new float[] {x, y});
                if (y != 0) {
                    byId.put(id, y);
                }
                if (x != 0) {
                    byId.put(Scrolling.across(id), x);
                }
            }
        });
        return byBox.isEmpty() ? NONE : new Offsets(Map.copyOf(byId), byBox);
    }

    private static float valueOf(Float f) {
        return f == null ? 0 : f;
    }

    /** Whether no box is scrolled. */
    public boolean isEmpty() {
        return byBox.isEmpty();
    }

    /** How far {@code box}'s content is moved left: its sideways offset, 0 when it does not scroll. */
    public float x(LayoutBox<?> box) {
        var o = byBox.get(box);
        return o == null ? 0 : o[0];
    }

    /** How far {@code box}'s content is moved up: its offset, 0 when it does not scroll. */
    public float y(LayoutBox<?> box) {
        var o = byBox.get(box);
        return o == null ? 0 : o[1];
    }

    /** {@code p}, a point on screen, in the plane of {@code box}'s content: moved by {@code box}'s offsets. */
    public Point inside(LayoutBox<?> box, Point p) {
        var o = byBox.get(box);
        return o == null ? p : new Point(p.x() + o[0], p.y() + o[1]);
    }

    /**
     * How far the box at {@code path.get(i)} stands from its laid-out place, as {x, y}, to subtract: the sum of the
     * offsets of the boxes above it on the path (the root first).
     */
    public float[] shift(List<? extends LayoutBox<?>> path, int i) {
        float x = 0;
        float y = 0;
        if (!byBox.isEmpty()) {
            if (path instanceof FocusTree.Trail<?> trail && i == path.size() - 1) {
                for (var at = trail.parent(); at != null; at = at.parent()) {
                    var o = byBox.get(at.last());
                    if (o != null) {
                        x += o[0];
                        y += o[1];
                    }
                }
            } else {
                for (int k = 0; k < i; k++) {
                    var o = byBox.get(path.get(k));
                    if (o != null) {
                        x += o[0];
                        y += o[1];
                    }
                }
            }
        }
        return new float[] {x, y};
    }

    /** Where {@code path.get(i)} stands on screen: its laid-out bounds moved by the offsets above it on the path. */
    public Rect screen(List<? extends LayoutBox<?>> path, int i) {
        var r = path.get(i).bounds();
        if (byBox.isEmpty()) {
            return r;
        }
        var s = shift(path, i);
        return s[0] == 0 && s[1] == 0 ? r : new Rect(r.x() - s[0], r.y() - s[1], r.width(), r.height());
    }

    /** The non-zero offsets by id, sideways ones under {@link Scrolling#across}. */
    public Map<NodeId, Float> byId() {
        return byId;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Offsets other && byId.equals(other.byId);
    }

    @Override
    public int hashCode() {
        return byId.hashCode();
    }

    @Override
    public String toString() {
        return "Offsets" + byId;
    }
}
