package lotus.api;

import java.util.Objects;

/**
 * A drag on a node with {@link Handler.OnDrag}: where it is in its life, and how far the pointer moved
 * since the button went down, in logical pixels. A program keeps what it had when the drag started (a
 * width, a position) and adds the distance, so a drag never drifts. Value type.
 *
 * @param phase started, moving or ended
 * @param dx    the distance moved right since the start
 * @param dy    the distance moved down since the start
 */
public record Drag(Phase phase, float dx, float dy) {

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
