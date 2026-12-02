package lotus.api;

import java.util.Arrays;
import java.util.Objects;

/**
 * The String-backed {@code Rope} of task 1.1, kept in the test sources as the reference the benchmark measures
 * the tree against: one {@link String} and an array of line starts, so every edit copies the text.
 */
final class StringRope implements CharSequence {

    private static final StringRope EMPTY = new StringRope("");

    private final String text;
    private final int[] starts;

    private StringRope(String text) {
        this.text = text;
        int n = 1;
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) {
            n++;
        }
        var s = new int[n];
        int k = 1;
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) {
            s[k++] = i + 1;
        }
        this.starts = s;
    }

    /** The empty text: one empty line. */
    public static StringRope empty() {
        return EMPTY;
    }

    /** A text holding {@code chars}, copied (a rope is returned as it is). */
    public static StringRope of(CharSequence chars) {
        Objects.requireNonNull(chars, "chars");
        if (chars instanceof StringRope r) {
            return r;
        }
        return chars.isEmpty() ? EMPTY : new StringRope(chars.toString());
    }

    /** How many UTF-16 code units. Target O(1). */
    @Override
    public int length() {
        return text.length();
    }

    /** The code unit at {@code index}. Target O(log n). */
    @Override
    public char charAt(int index) {
        return text.charAt(index);
    }

    /**
     * The text from {@code from} (inclusive) to {@code to} (exclusive), sharing this one's storage.
     * Target O(log n).
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= from <= to <= length()}
     */
    public StringRope slice(int from, int to) {
        Objects.checkFromToIndex(from, to, length());
        if (from == 0 && to == length()) {
            return this;
        }
        return of(text.substring(from, to));
    }

    /** {@link #slice}, as {@link CharSequence} asks for it. */
    @Override
    public StringRope subSequence(int start, int end) {
        return slice(start, end);
    }

    /** This text followed by {@code other}. Target O(log n). */
    public StringRope concat(StringRope other) {
        Objects.requireNonNull(other, "other");
        if (other.isEmpty()) {
            return this;
        }
        if (isEmpty()) {
            return other;
        }
        return new StringRope(text + other.text);
    }

    /**
     * This text with {@code [from, to)} replaced by {@code with}. Target O(log n).
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= from <= to <= length()}
     */
    public StringRope replace(int from, int to, StringRope with) {
        Objects.checkFromToIndex(from, to, length());
        return slice(0, from).concat(with).concat(slice(to, length()));
    }

    /** How many lines: one more than the number of {@code '\n'}. Target O(1). */
    public int lineCount() {
        return starts.length;
    }

    /**
     * The line {@code offset} is on, from 0; the offset of a line break is on the line it ends.
     * Target O(log n).
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= offset <= length()}
     */
    public int lineOf(int offset) {
        Objects.checkIndex(offset, length() + 1);
        int i = Arrays.binarySearch(starts, offset);
        return i >= 0 ? i : -i - 2;
    }

    /**
     * Where line {@code line} starts. Target O(log n).
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= line < lineCount()}
     */
    public int lineStart(int line) {
        Objects.checkIndex(line, lineCount());
        return starts[line];
    }

    /**
     * Where line {@code line} ends, before its line break. Target O(log n).
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= line < lineCount()}
     */
    public int lineEnd(int line) {
        Objects.checkIndex(line, lineCount());
        return line + 1 < starts.length ? starts[line + 1] - 1 : length();
    }

    /**
     * The offset at {@code column} UTF-16 units into line {@code line}, as a Language Server Protocol
     * position names it; a column past the line's end gives its end, a line past the last gives the end of
     * the text. Target O(log n).
     *
     * @throws IllegalArgumentException if {@code line} or {@code column} is negative
     */
    public int offsetOf(int line, int column) {
        if (line < 0 || column < 0) {
            throw new IllegalArgumentException("a position is never negative: " + line + ":" + column);
        }
        if (line >= lineCount()) {
            return length();
        }
        return lineStart(line) + Math.min(column, lineEnd(line) - lineStart(line));
    }

    /** {@code true} if both hold the same code units. */
    @Override
    public boolean equals(Object o) {
        return o instanceof StringRope r && text.equals(r.text);
    }

    /** The {@link String#hashCode} of the content, which a tree can combine from its chunks. */
    @Override
    public int hashCode() {
        return text.hashCode();
    }

    /** The whole text as a string. O(n): for tests, small texts and the boundaries that need a string. */
    @Override
    public String toString() {
        return text;
    }
}
