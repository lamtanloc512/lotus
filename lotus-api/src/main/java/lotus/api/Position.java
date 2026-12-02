package lotus.api;

/**
 * Where a caret stands in an editor, as people count: line and column from 1, columns in characters with
 * tabs expanded. Value type.
 *
 * <p>The caret is where the selection ends as the user made it, so a selection dragged backwards has its caret at
 * its start and its {@code anchor} at its end. {@link #start()} and {@link #end()} are the selected text's bounds
 * whichever way it was made.
 *
 * @param line      the line, from 1
 * @param column    the column, from 1
 * @param index     the UTF-16 index of the caret in the text
 * @param selected  how many UTF-16 units are selected (0 for a bare caret)
 * @param anchor    the UTF-16 index the selection started from (the caret's own index for a bare caret)
 */
public record Position(int line, int column, int index, int selected, int anchor) {

    /**
     * @throws IllegalArgumentException if {@code selected} is not the distance between {@code index} and
     *                                  {@code anchor}
     */
    public Position {
        if (selected < 0 || Math.abs(index - anchor) != selected) {
            throw new IllegalArgumentException("a selection of " + selected + " units has its caret at " + index
                    + " and its anchor at " + anchor);
        }
    }

    /** A caret with {@code selected} units selected before it: a selection made forwards. */
    public Position(int line, int column, int index, int selected) {
        this(line, column, index, selected, index - selected);
    }

    /** Where the selection starts in the text: the caret's index when nothing is selected. */
    public int start() {
        return Math.min(index, anchor);
    }

    /** Where the selection ends in the text: the caret's index when nothing is selected. */
    public int end() {
        return Math.max(index, anchor);
    }

    /** Whether the selection was made backwards: its caret is at its start. */
    public boolean backwards() {
        return selected > 0 && index < anchor;
    }
}
