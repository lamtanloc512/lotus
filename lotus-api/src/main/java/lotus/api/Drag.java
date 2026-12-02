package lotus.api;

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
 */
public record Drag(Phase phase, float dx, float dy, float x, float y) {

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
    }
}
