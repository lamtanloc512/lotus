package lotus.api;

import java.util.Arrays;
import java.util.Objects;

/**
 * An editor's text: an immutable sequence of UTF-16 code units with a line index, cheap to slice, join and
 * edit, so a view can hold it in state and undo can keep old versions. Value type, safe to share between
 * threads.
 *
 * <p>Offsets are UTF-16 code units, as in {@link String}, {@link TextRange} and the Language Server
 * Protocol's default position encoding. Lines are separated by {@code '\n'} alone; a {@code '\r'} is an
 * ordinary character here (files are read with their line ends normalised). A text with {@code n} line
 * breaks has {@code n + 1} lines; the offset of a line break belongs to the line it ends.
 *
 * <p>This is the reference implementation of task 1.1 (see {@code docs/research/text-model.md}): it keeps
 * one {@link String} and an array of line starts, so every edit copies. Task 1.2 replaces the inside with a
 * balanced tree of chunks that shares unchanged subtrees between versions; the public methods, their
 * complexity targets below and the laws stay.
 *
 * <p>Laws ({@code RopeLawsTest}):
 * <ul>
 *   <li>{@code of(s).toString().equals(s)}; {@code length} and {@code charAt} agree with the string;</li>
 *   <li>{@link #concat} is associative and {@link #empty()} is its identity; lengths add;</li>
 *   <li>{@code t.slice(0, k).concat(t.slice(k, t.length())).equals(t)} for every {@code k};</li>
 *   <li>equality is by content, and {@code of(s).hashCode() == s.hashCode()};</li>
 *   <li>{@code lineCount()} is one more than the number of {@code '\n'}, and
 *       {@code a.concat(b).lineCount() == a.lineCount() + b.lineCount() - 1};</li>
 *   <li>line {@code i} runs from {@link #lineStart} to {@link #lineEnd}, holds no {@code '\n'}, and the
 *       next line starts one past its end; {@link #lineOf} is the line whose range holds the offset;</li>
 *   <li>{@code offsetOf(lineOf(o), o - lineStart(lineOf(o))) == o};</li>
 *   <li>replacing a range and then replacing the result with the old slice gives the text back.</li>
 * </ul>
 */
public final class Rope implements CharSequence {

    private static final Rope EMPTY = new Rope("");

    private final String text;
    private final int[] starts;

    private Rope(String text) {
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
    public static Rope empty() {
        return EMPTY;
    }

    /** A text holding {@code chars}, copied (a rope is returned as it is). */
    public static Rope of(CharSequence chars) {
        Objects.requireNonNull(chars, "chars");
        if (chars instanceof Rope r) {
            return r;
        }
        return chars.isEmpty() ? EMPTY : new Rope(chars.toString());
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
    public Rope slice(int from, int to) {
        Objects.checkFromToIndex(from, to, length());
        if (from == 0 && to == length()) {
            return this;
        }
        return of(text.substring(from, to));
    }

    /** {@link #slice}, as {@link CharSequence} asks for it. */
    @Override
    public Rope subSequence(int start, int end) {
        return slice(start, end);
    }

    /** This text followed by {@code other}. Target O(log n). */
    public Rope concat(Rope other) {
        Objects.requireNonNull(other, "other");
        if (other.isEmpty()) {
            return this;
        }
        if (isEmpty()) {
            return other;
        }
        return new Rope(text + other.text);
    }

    /**
     * This text with {@code [from, to)} replaced by {@code with}. Target O(log n).
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= from <= to <= length()}
     */
    public Rope replace(int from, int to, Rope with) {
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
        return o instanceof Rope r && text.equals(r.text);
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
