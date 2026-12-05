package lotus.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import lotus.api.Node;

/**
 * What the windowed columns ({@link lotus.api.Style#windowed}) of a tree are laid out for: how far each scrolling box
 * is scrolled on screen, as the runtime keeps it ({@link Interaction#windows}). A scrolling box missing from it shows
 * its start, or its end when it is anchored there.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param offsets by scrolling box, how far its content is moved up
 */
public record Windows(Map<NodeId, Float> offsets) {

    /** No scrolling box has moved: each shows its anchor. */
    public static final Windows NONE = new Windows(Map.of());

    public Windows {
        offsets = Map.copyOf(offsets);
    }

    /**
     * A windowed column as laid out: which of its children have boxes ({@code first} to {@code last}; none when
     * {@code last < first}), and the offsets of its scrolling box for which no child without a box shows
     * ({@code from} to {@code to}, unbounded at an end whose children all have boxes).
     *
     * <p>Value type, but for the index of its keys built the first time one is looked up.
     */
    public static final class Placed {

        private final NodeId scroller;
        private final NodeId column;
        private final Node.Box<?> box;
        private final int first;
        private final int last;
        private final float from;
        private final float to;
        private final boolean endAnchored;
        private final float max;
        private volatile Map<Object, Integer> keys;

        Placed(NodeId scroller, NodeId column, Node.Box<?> box, int first, int last, float from, float to,
               boolean endAnchored, float max) {
            this.scroller = Objects.requireNonNull(scroller, "scroller");
            this.column = Objects.requireNonNull(column, "column");
            this.box = Objects.requireNonNull(box, "box");
            this.first = first;
            this.last = last;
            this.from = from;
            this.to = to;
            this.endAnchored = endAnchored;
            this.max = max;
        }

        /** The scrolling box the column shows in. */
        public NodeId scroller() {
            return scroller;
        }

        /** The column. */
        public NodeId column() {
            return column;
        }

        /** How many children the column has, with a box or not. */
        public int count() {
            return box.children().size();
        }

        /** The index of the column's child keyed {@code key}, or -1. */
        public int indexOf(Object key) {
            var known = keys;
            if (known == null) {
                var made = new HashMap<Object, Integer>();
                var children = box.children();
                for (int i = 0; i < children.size(); i++) {
                    if (children.get(i) instanceof Node.Keyed<?> k) {
                        made.put(k.key(), i);
                    }
                }
                known = made;
                keys = known;
            }
            return known.getOrDefault(key, -1);
        }

        /** Whether the column has a child keyed {@code key} but gave it no box. */
        public boolean holds(Object key) {
            int i = indexOf(key);
            return i >= 0 && (i < first || i > last);
        }

        /** Whether every child its scrolling box shows for {@code windows} has a box. */
        public boolean covers(Windows windows) {
            float at = offset(windows.offsets().get(scroller), endAnchored, max);
            return at >= from - EPSILON && at <= to + EPSILON;
        }

        private static final float EPSILON = 0.5f;
    }

    /** The offset a scrolling box that can scroll {@code max} shows for {@code at}: its anchor when it never moved. */
    static float offset(Float at, boolean endAnchored, float max) {
        return at == null ? (endAnchored ? max : 0) : Math.clamp(at, 0, max);
    }
}
