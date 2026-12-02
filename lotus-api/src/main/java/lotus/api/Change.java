package lotus.api;

import java.util.Objects;

/**
 * One edit of an editor's text, as {@link Node.Editor}'s {@code onChange} reports it: the text before, the
 * {@link Delta}, and the text after. A program keeps {@link #after()}; a consumer that works by edits (a
 * language server, an incremental parser, undo) reads {@link #delta()} and positions in {@link #before()}.
 *
 * <p>Value type. Built only by {@link #of}, so {@code after().equals(delta().apply(before()))} always holds
 * and the three can never disagree.
 */
public final class Change {

    private final Rope before;
    private final Delta delta;
    private final Rope after;

    private Change(Rope before, Delta delta, Rope after) {
        this.before = before;
        this.delta = delta;
        this.after = after;
    }

    /**
     * {@code delta} applied to {@code before}.
     *
     * @throws IllegalArgumentException if {@code delta} is not for a text of {@code before}'s length
     */
    public static Change of(Rope before, Delta delta) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(delta, "delta");
        return new Change(before, delta, delta.apply(before));
    }

    /** The text the edit applied to. */
    public Rope before() {
        return before;
    }

    /** What the edit replaced. */
    public Delta delta() {
        return delta;
    }

    /** The text after the edit. */
    public Rope after() {
        return after;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Change c && before.equals(c.before) && delta.equals(c.delta);
    }

    @Override
    public int hashCode() {
        return 31 * before.hashCode() + delta.hashCode();
    }

    @Override
    public String toString() {
        return "Change[" + delta + "]";
    }
}
