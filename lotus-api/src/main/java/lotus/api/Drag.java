package lotus.api;

import java.util.List;
import java.util.Objects;

/**
 * A drag on a node with {@link Handler.OnDrag}: where it is in its life, and how far the pointer moved
 * since the button went down, in logical pixels, and where it is in the window. A program either keeps what
 * it had when the drag started (a width, a position) and adds the distance, or reads the pointer's place
 * (a splitter at the pointer); either way a drag never drifts. Value type.
 *
 * @param phase started, moving or ended
 * @param dx    the distance moved right since the start
 * @param dy    the distance moved down since the start
 * @param x     the pointer's distance from the window's left edge now
 * @param y     the pointer's distance from the window's top edge now
 * @param within the box of the dragged node's parent, from the window's top-left corner, as laid out when the
 *               drag started ({@link Room#NONE} when unknown): a splitter between two panes reads where the
 *               pointer is in it as a fraction
 * @param over   the keys of the keyed nodes under the pointer now, innermost first: where a dragged tab would
 *               land
 */
public record Drag(Phase phase, float dx, float dy, float x, float y, Room within, List<Object> over) {

    /** A box in logical pixels from the window's top-left corner. Value type. */
    public record Room(float x, float y, float width, float height) {
        /** No box known. */
        public static final Room NONE = new Room(0, 0, 0, 0);

        /**
         * Where {@code px} lies across this box along {@code axis} ({@link Axis#ROW}: left to right), from 0 to 1;
         * 0.5 for a box with no size.
         */
        public float fraction(Axis axis, float px) {
            float start = axis == Axis.ROW ? x : y;
            float size = axis == Axis.ROW ? width : height;
            return size <= 0 ? 0.5f : Math.max(0, Math.min(1, (px - start) / size));
        }
    }

    /** A drag whose parent's box is not known. */
    public Drag(Phase phase, float dx, float dy, float x, float y) {
        this(phase, dx, dy, x, y, Room.NONE);
    }

    /** A drag over no keyed node. */
    public Drag(Phase phase, float dx, float dy, float x, float y, Room within) {
        this(phase, dx, dy, x, y, within, List.of());
    }

    /** Where the drag is. */
    public enum Phase {
        /** The button went down on the node. */
        START,
        /** The pointer moved with the button held. */
        MOVE,
        /** The button came up. */
        END
    }

    public Drag {
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(within, "within");
        over = List.copyOf(over);
    }

    /** Where the pointer is across the parent's box along {@code axis}, from 0 to 1 (see {@link Room#fraction}). */
    public float fraction(Axis axis) {
        return within.fraction(axis, axis == Axis.ROW ? x : y);
    }
}
