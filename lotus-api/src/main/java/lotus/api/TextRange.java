package lotus.api;

/**
 * A span of text, as UTF-16 indices: {@code start} inclusive, {@code end} exclusive. Value type.
 *
 * @param start where it starts
 * @param end   where it ends, at least {@code start}
 */
public record TextRange(int start, int end) {

    /**
     * @throws IllegalArgumentException if {@code start} is negative or after {@code end}
     */
    public TextRange {
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("bad range " + start + ".." + end);
        }
    }

    /** How many UTF-16 units it spans. */
    public int length() {
        return end - start;
    }
}
