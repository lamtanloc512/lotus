package lotus.api;

import java.io.IOException;
import java.io.Reader;
import java.util.Objects;
import lotus.api.RopeTree.Node;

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
 * <p>Inside is a persistent B-tree of chunks (see {@code docs/research/text-model.md} and
 * {@link RopeTree}): every node caches the length, line breaks and hash of its subtree, an edit builds
 * O(log n) new nodes and shares the rest with the version before, and nothing changes after construction.
 * A text longer than one chunk is cut into chunks of 512 to 2048 units, never between the halves of a
 * surrogate pair. Texts that arrive in pieces (a file read through a {@link Reader}) go through
 * {@link Builder}, which costs O(n) and never holds the whole text as one string.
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

    private static final Rope EMPTY = new Rope(RopeTree.DEFAULT, RopeTree.EMPTY);

    private final RopeTree tree;
    private final Node root;

    private Rope(RopeTree tree, Node root) {
        this.tree = tree;
        this.root = root;
    }

    private static Rope wrap(RopeTree tree, Node root) {
        return root.length() == 0 && tree == RopeTree.DEFAULT ? EMPTY : new Rope(tree, root);
    }

    private Rope wrap(Node node) {
        return wrap(tree, node);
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
        return of(RopeTree.DEFAULT, chars);
    }

    /** {@link #of} with a chosen tree shape, for tests that want deep trees from short texts. */
    static Rope of(RopeTree shape, CharSequence chars) {
        return builder(shape).append(chars).build();
    }

    /**
     * The text {@code reader} yields, read to its end. Costs O(n); the chunks are cut as they arrive, so a
     * large file is never held as one string. The reader is not closed.
     *
     * @throws IOException if the reader does
     */
    public static Rope read(Reader reader) throws IOException {
        Objects.requireNonNull(reader, "reader");
        return wrap(RopeTree.DEFAULT, RopeTree.DEFAULT.builder().read(reader).build());
    }

    /** A builder for a text that arrives in pieces. */
    public static Builder builder() {
        return builder(RopeTree.DEFAULT);
    }

    static Builder builder(RopeTree shape) {
        return new Builder(shape);
    }

    /**
     * Collects a text piece by piece, in order, and builds a balanced tree in time linear in the whole,
     * with one copy of each unit. For a text that arrives as a stream, where {@link Rope#of} would first
     * need it as one string. Mutable and confined to one thread; {@link #build()} empties it, so it can be
     * used again.
     */
    public static final class Builder {

        private final RopeTree shape;
        private final RopeTree.Builder tree;

        private Builder(RopeTree shape) {
            this.shape = shape;
            this.tree = shape.builder();
        }

        /** Appends {@code chars}, copied. A {@link String} or a {@link Rope} goes by chunks, any other sequence by {@code charAt}. */
        public Builder append(CharSequence chars) {
            Objects.requireNonNull(chars, "chars");
            if (chars instanceof Rope r) {
                RopeTree.appendChunks(r.root, tree);
            } else {
                tree.append(chars);
            }
            return this;
        }

        /**
         * Appends what {@code reader} yields until its end. The reader is not closed.
         *
         * @throws IOException if the reader does
         */
        public Builder append(Reader reader) throws IOException {
            Objects.requireNonNull(reader, "reader");
            tree.read(reader);
            return this;
        }

        /** The text collected so far, which the builder then forgets. */
        public Rope build() {
            return wrap(shape, tree.build());
        }
    }

    /** How many UTF-16 code units. Target O(1). */
    @Override
    public int length() {
        return root.length();
    }

    /** The code unit at {@code index}. Target O(log n). */
    @Override
    public char charAt(int index) {
        Objects.checkIndex(index, length());
        return RopeTree.charAt(root, index);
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
        return wrap(tree.slice(root, from, to));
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
        Math.addExact(length(), other.length());
        return new Rope(tree, tree.concat(root, other.root));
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
        return root.lines() + 1;
    }

    /**
     * The line {@code offset} is on, from 0; the offset of a line break is on the line it ends.
     * Target O(log n).
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= offset <= length()}
     */
    public int lineOf(int offset) {
        Objects.checkIndex(offset, length() + 1);
        return RopeTree.lineOf(root, offset);
    }

    /**
     * Where line {@code line} starts. Target O(log n).
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= line < lineCount()}
     */
    public int lineStart(int line) {
        Objects.checkIndex(line, lineCount());
        return line == 0 ? 0 : RopeTree.lineStart(root, line);
    }

    /**
     * Where line {@code line} ends, before its line break. Target O(log n).
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= line < lineCount()}
     */
    public int lineEnd(int line) {
        Objects.checkIndex(line, lineCount());
        return line + 1 < lineCount() ? RopeTree.lineStart(root, line + 1) - 1 : length();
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

    /**
     * How many characters this text and {@code other} start with in common. Parts the two share (an edit's
     * result shares all but the edited path with what it was made from) are passed over unread.
     */
    public int commonPrefix(Rope other) {
        return RopeTree.common(root, other.root, false);
    }

    /** How many characters this text and {@code other} end with in common; see {@link #commonPrefix}. */
    public int commonSuffix(Rope other) {
        return RopeTree.common(root, other.root, true);
    }

    /**
     * {@code true} if both hold the same code units. O(1) when the lengths, line counts or hashes differ;
     * otherwise the two trees are walked in step and subtrees they share are skipped, so two versions of one
     * text compare in about the time of what the edits between them touched, and two unrelated equal texts in
     * O(n).
     */
    @Override
    public boolean equals(Object o) {
        return o == this || o instanceof Rope r && RopeTree.same(root, r.root);
    }

    /**
     * Whether the text is {@code s}, without building a string: by length and hash first, so a text that differs
     * answers at once. Law: {@code contentEquals(s) == toString().equals(s)}.
     */
    public boolean contentEquals(String s) {
        return s.length() == length() && s.hashCode() == hashCode() && RopeTree.matches(root, s, 0) == s.length();
    }

    /** The {@link String#hashCode} of the content, which a tree can combine from its chunks. */
    @Override
    public int hashCode() {
        return root.hash();
    }

    /** The whole text as a string. O(n): for tests, small texts and the boundaries that need a string. */
    @Override
    public String toString() {
        var out = new StringBuilder(length());
        RopeTree.appendTo(root, out);
        return out.toString();
    }

    /** The tree, for the tests that count nodes. */
    Node root() {
        return root;
    }

    /** Throws {@link IllegalStateException} if the tree breaks a shape invariant; see {@link RopeTree}. */
    void check() {
        tree.check(root);
    }
}
