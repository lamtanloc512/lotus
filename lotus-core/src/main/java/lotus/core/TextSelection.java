package lotus.core;

import java.util.Objects;

/**
 * A selection of rendered text ({@link lotus.api.Style#selectable}): from where the drag began to where the pointer
 * is, possibly across many {@link lotus.api.Node.Text} nodes. The runtime keeps it in {@link Interaction.State}; a
 * view never sees it. Its texts are named by {@link NodeId}, so it lasts while they keep their ids (a transcript
 * that grows keeps it).
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param anchor where the drag began
 * @param focus  where it is now, before or after the anchor
 */
public record TextSelection(Mark anchor, Mark focus) {

    public TextSelection {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(focus, "focus");
    }

    /**
     * A place in a text: before its character {@code index}.
     *
     * @param text  the text node
     * @param index a UTF-16 index into its content, from 0 to its length
     */
    public record Mark(NodeId text, int index) {
        /**
         * @throws IllegalArgumentException if {@code index} is negative
         */
        public Mark {
            Objects.requireNonNull(text, "text");
            if (index < 0) {
                throw new IllegalArgumentException("index must be >= 0, got " + index);
            }
        }
    }

    /** {@code true} when it holds no character: the anchor is the focus. */
    public boolean isEmpty() {
        return anchor.equals(focus);
    }
}
