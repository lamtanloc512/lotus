package lotus.api;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * An edit as data: which ranges of a text of {@code lengthBefore} UTF-16 units are replaced, and with what.
 * One delta holds every range one user action changes (typing at several carets is one delta). Value type.
 *
 * <p>Normal form, kept by the constructor: replacements are sorted, none is empty (it deletes or inserts
 * something), and two of them are always separated by at least one kept character; touching ones are
 * merged ({@code [0,1)->"a"} then {@code [1,2)->"b"} is {@code [0,2)->"ab"}). So two deltas that keep the
 * same characters and insert the same text between them are equal.
 *
 * <p>Laws ({@code DeltaLawsTest}), for a text {@code t} of length {@code lengthBefore}:
 * <ul>
 *   <li>apply: {@code d.apply(t).length() == d.lengthAfter()};</li>
 *   <li>identity: {@code identity(n).apply(t)} is {@code t}, and {@code identity} is a unit of {@link #then}
 *       on both sides;</li>
 *   <li>compose: {@code a.then(b).apply(t)} is {@code b.apply(a.apply(t))}, and {@link #then} is
 *       associative;</li>
 *   <li>invert: {@code d.invert(t).apply(d.apply(t))} is {@code t}, and
 *       {@code d.invert(t).invert(d.apply(t))} is {@code d};</li>
 *   <li>map: {@link #map} is monotone, {@code BEFORE} never lands after {@code AFTER}, a kept character's
 *       offset mapped {@code AFTER} lands on the same character, and mapping through {@code a.then(b)} is
 *       mapping through {@code a} then {@code b} for every offset outside the composed replacements;</li>
 *   <li>the inverse of {@code a.then(b)} is the inverse of {@code b} then the inverse of {@code a};</li>
 *   <li>diff: {@code diff(a, b).apply(a)} is {@code b}, with at most one replacement.</li>
 * </ul>
 *
 * @param lengthBefore the length of the text it applies to
 * @param replacements what it replaces, in normal form
 */
public record Delta(int lengthBefore, List<Replace> replacements) {

    /**
     * Replaces {@code [from, to)} of the text before with {@code text}. An insertion has {@code from == to};
     * a deletion has empty {@code text}.
     *
     * @param from where the replaced range starts, in the text before
     * @param to   where it ends, exclusive
     * @param text what takes its place
     */
    public record Replace(int from, int to, Rope text) {
        /**
         * @throws IllegalArgumentException if {@code from} is negative or after {@code to}
         */
        public Replace {
            Objects.requireNonNull(text, "text");
            if (from < 0 || to < from) {
                throw new IllegalArgumentException("bad range " + from + ".." + to);
            }
        }
    }

    /**
     * Which side an offset sticks to when text is inserted exactly there, or when the text around it is
     * replaced: {@code BEFORE} stays before the new text, {@code AFTER} moves past it.
     */
    public enum Bias {
        BEFORE, AFTER
    }

    /**
     * Puts {@code replacements} in normal form.
     *
     * @throws IllegalArgumentException if {@code lengthBefore} is negative, or the replacements are out of
     *                                  order, overlap, or reach past {@code lengthBefore}
     */
    public Delta {
        if (lengthBefore < 0) {
            throw new IllegalArgumentException("negative length " + lengthBefore);
        }
        replacements = normalise(lengthBefore, replacements);
    }

    /** Changes nothing in a text of {@code length}. */
    public static Delta identity(int length) {
        return new Delta(length, List.of());
    }

    /** Replaces {@code [from, to)} of a text of {@code length} with {@code text}. */
    public static Delta replace(int length, int from, int to, Rope text) {
        return new Delta(length, List.of(new Replace(from, to, text)));
    }

    /**
     * The smallest single replacement that turns {@code before} into {@code after}: everything between
     * their common start and their common end.
     */
    public static Delta diff(Rope before, Rope after) {
        int max = Math.min(before.length(), after.length());
        int prefix = 0;
        while (prefix < max && before.charAt(prefix) == after.charAt(prefix)) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < max - prefix
                && before.charAt(before.length() - 1 - suffix) == after.charAt(after.length() - 1 - suffix)) {
            suffix++;
        }
        return replace(before.length(), prefix, before.length() - suffix,
                after.slice(prefix, after.length() - suffix));
    }

    /** {@code true} if it changes nothing. */
    public boolean isIdentity() {
        return replacements.isEmpty();
    }

    /** The length of the text it produces. */
    public int lengthAfter() {
        int n = lengthBefore;
        for (var r : replacements) {
            n += r.text().length() - (r.to() - r.from());
        }
        return n;
    }

    /**
     * {@code text} with this delta applied.
     *
     * @throws IllegalArgumentException if {@code text}'s length is not {@code lengthBefore}
     */
    public Rope apply(Rope text) {
        requireBase(text);
        var out = Rope.empty();
        int at = 0;
        for (var r : replacements) {
            out = out.concat(text.slice(at, r.from())).concat(r.text());
            at = r.to();
        }
        return out.concat(text.slice(at, lengthBefore));
    }

    /**
     * This delta, then {@code next}: one delta with the effect of both, as when consecutive typing becomes
     * one undo step.
     *
     * @throws IllegalArgumentException if {@code next} does not apply to this delta's result
     */
    public Delta then(Delta next) {
        Objects.requireNonNull(next, "next");
        if (next.lengthBefore() != lengthAfter()) {
            throw new IllegalArgumentException("a delta for length " + next.lengthBefore()
                    + " cannot follow one that leaves length " + lengthAfter());
        }
        var a = new ArrayDeque<>(ops());
        var b = new ArrayDeque<>(next.ops());
        var out = new ArrayList<Op>();
        while (!a.isEmpty() || !b.isEmpty()) {
            var x = a.peekFirst();
            var y = b.peekFirst();
            if (x instanceof Delete) {
                out.add(a.removeFirst());
                continue;
            }
            if (y instanceof Insert) {
                out.add(b.removeFirst());
                continue;
            }
            int k = Math.min(x.length(), y.length());
            a.removeFirst();
            b.removeFirst();
            if (x.length() > k) {
                a.addFirst(x.drop(k));
            }
            if (y.length() > k) {
                b.addFirst(y.drop(k));
            }
            switch (x) {
                case Retain _ -> out.add(y instanceof Retain ? new Retain(k) : new Delete(k));
                case Insert i -> {
                    if (y instanceof Retain) {
                        out.add(new Insert(i.text().slice(0, k)));
                    }
                }
                case Delete _ -> throw new AssertionError("deletions are taken first");
            }
        }
        return fromOps(lengthBefore, out);
    }

    /**
     * The delta that undoes this one: applied to {@code apply(before)} it gives {@code before} back. The
     * text it puts back is sliced from {@code before}, so undoing a huge deletion copies nothing.
     *
     * @throws IllegalArgumentException if {@code before}'s length is not {@code lengthBefore}
     */
    public Delta invert(Rope before) {
        requireBase(before);
        var out = new ArrayList<Replace>(replacements.size());
        int shift = 0;
        for (var r : replacements) {
            int from = r.from() + shift;
            out.add(new Replace(from, from + r.text().length(), before.slice(r.from(), r.to())));
            shift += r.text().length() - (r.to() - r.from());
        }
        return new Delta(lengthAfter(), out);
    }

    /**
     * Where {@code offset} in the text before is in the text after: a caret, a selection end, a mark. An
     * offset strictly inside a replaced range, or exactly where text is only inserted, goes to the start of
     * the new text ({@link Bias#BEFORE}) or its end ({@link Bias#AFTER}); at the start of a replaced range it
     * goes to the start, at its end to the end.
     *
     * @throws IndexOutOfBoundsException unless {@code 0 <= offset <= lengthBefore}
     */
    public int map(int offset, Bias bias) {
        Objects.checkIndex(offset, lengthBefore + 1);
        Objects.requireNonNull(bias, "bias");
        int shift = 0;
        for (var r : replacements) {
            if (offset < r.from()) {
                break;
            }
            int from = r.from() + shift;
            int end = from + r.text().length();
            if (r.from() == r.to() && offset == r.from()) {
                return bias == Bias.BEFORE ? from : end;
            }
            if (offset == r.from() && r.from() < r.to()) {
                return from;
            }
            if (offset < r.to()) {
                return bias == Bias.BEFORE ? from : end;
            }
            shift += r.text().length() - (r.to() - r.from());
        }
        return offset + shift;
    }

    private void requireBase(Rope text) {
        Objects.requireNonNull(text, "text");
        if (text.length() != lengthBefore) {
            throw new IllegalArgumentException("a delta for length " + lengthBefore + " applied to length "
                    + text.length());
        }
    }

    private static List<Replace> normalise(int length, List<Replace> replacements) {
        var out = new ArrayList<Replace>(replacements.size());
        int last = 0;
        for (var r : replacements) {
            Objects.requireNonNull(r, "replacement");
            if (r.from() < last || r.to() > length) {
                throw new IllegalArgumentException("replacement " + r.from() + ".." + r.to()
                        + " out of order, overlapping, or past length " + length);
            }
            if (!out.isEmpty() && out.getLast().to() == r.from()) {
                var p = out.removeLast();
                out.add(new Replace(p.from(), r.to(), p.text().concat(r.text())));
            } else if (r.from() < r.to() || !r.text().isEmpty()) {
                out.add(r);
            }
            last = r.to();
        }
        return List.copyOf(out);
    }

    // ---- composition, as retain / delete / insert steps over the text before ------------------------

    private sealed interface Op permits Retain, Delete, Insert {
        int length();

        Op drop(int k);
    }

    private record Retain(int length) implements Op {
        public Op drop(int k) {
            return new Retain(length - k);
        }
    }

    private record Delete(int length) implements Op {
        public Op drop(int k) {
            return new Delete(length - k);
        }
    }

    private record Insert(Rope text) implements Op {
        public int length() {
            return text.length();
        }

        public Op drop(int k) {
            return new Insert(text.slice(k, text.length()));
        }
    }

    private List<Op> ops() {
        var out = new ArrayList<Op>();
        int at = 0;
        for (var r : replacements) {
            if (r.from() > at) {
                out.add(new Retain(r.from() - at));
            }
            if (r.to() > r.from()) {
                out.add(new Delete(r.to() - r.from()));
            }
            if (!r.text().isEmpty()) {
                out.add(new Insert(r.text()));
            }
            at = r.to();
        }
        if (lengthBefore > at) {
            out.add(new Retain(lengthBefore - at));
        }
        return out;
    }

    private static Delta fromOps(int length, List<Op> ops) {
        var out = new ArrayList<Replace>();
        int at = 0;
        int start = -1;
        var text = Rope.empty();
        for (var op : ops) {
            switch (op) {
                case Retain(var n) -> {
                    if (start >= 0) {
                        out.add(new Replace(start, at, text));
                        start = -1;
                        text = Rope.empty();
                    }
                    at += n;
                }
                case Delete(var n) -> {
                    start = start >= 0 ? start : at;
                    at += n;
                }
                case Insert(var t) -> {
                    start = start >= 0 ? start : at;
                    text = text.concat(t);
                }
            }
        }
        if (start >= 0) {
            out.add(new Replace(start, at, text));
        }
        return new Delta(length, out);
    }
}
