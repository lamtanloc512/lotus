package lotus.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import lotus.api.Delta;
import lotus.api.Rope;

/**
 * An editor's selections, several at once (task 1.5): a value. Each is an anchor and a head (where the caret
 * is); they are kept sorted by where they start, and selections that overlap or touch are one. One of them is the
 * primary: the one the view scrolls to and single-selection commands act on.
 *
 * <p>An edit at every selection is one {@link Delta} with one replacement per selection, which the normal form
 * makes possible (the replacements are in order and apart); afterwards each selection's ends move through the
 * delta, a caret that typed landing after its own text.
 *
 * <p>Laws ({@code SelectionsLawsTest}): the normal form is sorted, apart and idempotent, does not depend on the
 * order the selections were given in, and covers exactly what they covered; the primary's head stays inside
 * the primary; typing at every selection is the same text as typing at each, last first, and leaves one caret
 * after each insertion; mapping through no change changes nothing.
 *
 * @param ranges  the selections, sorted, neither overlapping nor touching
 * @param primary the index of the primary one in {@code ranges}
 */
public record Selections(List<Range> ranges, int primary) {

    /**
     * One selection: {@code anchor} where it began, {@code head} where the caret is (either may be the larger).
     */
    public record Range(int anchor, int head) {
        public Range {
            if (anchor < 0 || head < 0) {
                throw new IllegalArgumentException("negative offset in " + anchor + ".." + head);
            }
        }

        /** A caret at {@code at}, nothing selected. */
        public static Range caret(int at) {
            return new Range(at, at);
        }

        /** Where it starts. */
        public int start() {
            return Math.min(anchor, head);
        }

        /** Where it ends. */
        public int end() {
            return Math.max(anchor, head);
        }

        /** Whether it selects nothing. */
        public boolean empty() {
            return anchor == head;
        }

        /** Whether its caret is at its start. */
        public boolean backwards() {
            return head < anchor;
        }

        /** {@code [start, end)} in the same direction as this one. */
        static Range spanning(int start, int end, boolean backwards) {
            return backwards ? new Range(end, start) : new Range(start, end);
        }
    }

    /**
     * Checks the normal form.
     *
     * @throws IllegalArgumentException if there are none, they are out of order, overlap or touch, or the
     *                                  primary is not one of them; {@link #of} makes the normal form
     */
    public Selections {
        ranges = List.copyOf(ranges);
        if (ranges.isEmpty()) {
            throw new IllegalArgumentException("no selection");
        }
        for (int i = 1; i < ranges.size(); i++) {
            if (ranges.get(i).start() <= ranges.get(i - 1).end()) {
                throw new IllegalArgumentException("selections " + ranges.get(i - 1) + " and " + ranges.get(i)
                        + " overlap, touch or are out of order");
            }
        }
        Objects.checkIndex(primary, ranges.size());
    }

    /** One selection. */
    public static Selections single(int anchor, int head) {
        return new Selections(List.of(new Range(anchor, head)), 0);
    }

    /**
     * {@code ranges} in normal form: sorted by start, and those that overlap or touch made one, spanning them all.
     * A joined selection points the way the primary does if it holds the primary, else the way the first of them
     * does (a forward one first among equals). The primary is the one that holds {@code ranges.get(primary)}.
     */
    public static Selections of(List<Range> ranges, int primary) {
        Objects.checkIndex(primary, ranges.size());
        var main = ranges.get(primary);
        var sorted = new ArrayList<>(ranges);
        sorted.sort(Comparator.comparingInt(Range::start).thenComparingInt(Range::end)
                .thenComparing(Range::backwards));
        var out = new ArrayList<Range>();
        int at = -1;
        int start = 0;
        int end = -1;
        boolean backwards = false;
        boolean holdsMain = false;
        for (var r : sorted) {
            if (end >= 0 && r.start() <= end) {
                end = Math.max(end, r.end());
            } else {
                if (end >= 0) {
                    out.add(Range.spanning(start, end, backwards));
                }
                start = r.start();
                end = r.end();
                backwards = r.backwards();
                holdsMain = false;
            }
            if (!holdsMain && at < 0 && r.equals(main)) {
                holdsMain = true;
                at = out.size();
                backwards = r.backwards();
            }
        }
        out.add(Range.spanning(start, end, backwards));
        return new Selections(out, at);
    }

    /** The primary selection. */
    public Range main() {
        return ranges.get(primary);
    }

    /** These selections and {@code more}, which becomes the primary. */
    public Selections add(Range more) {
        var all = new ArrayList<>(ranges);
        all.add(more);
        return of(all, all.size() - 1);
    }

    /** Only the primary selection. */
    public Selections primaryOnly() {
        return new Selections(List.of(main()), 0);
    }

    /**
     * Where the selections are after {@code delta}: a caret sticks after text inserted at it; a selection keeps
     * its ends inside what it selected (text inserted at its edges stays outside it). Selections the delta makes
     * meet are made one.
     */
    public Selections map(Delta delta) {
        var out = new ArrayList<Range>(ranges.size());
        for (var r : ranges) {
            if (r.empty()) {
                out.add(Range.caret(delta.map(r.head(), Delta.Bias.AFTER)));
            } else {
                int start = delta.map(r.start(), Delta.Bias.AFTER);
                int end = Math.max(start, delta.map(r.end(), Delta.Bias.BEFORE));
                out.add(Range.spanning(start, end, r.backwards()));
            }
        }
        return of(out, primary);
    }

    /**
     * An edit made at every selection, and the selections after it.
     *
     * @param delta what it does to the text: one replacement per selection
     * @param after the selections after it
     */
    public record Edited(Delta delta, Selections after) {
    }

    /**
     * Each selection replaced by what {@code with} gives for it, as one delta on a text of {@code length}; afterwards a
     * caret after each replacement.
     *
     * @throws IllegalArgumentException if a selection reaches past {@code length}
     */
    public Edited replace(int length, Function<? super Range, ? extends CharSequence> with) {
        var replacements = new ArrayList<Delta.Replace>(ranges.size());
        for (var r : ranges) {
            replacements.add(new Delta.Replace(r.start(), r.end(), Rope.of(with.apply(r))));
        }
        var delta = new Delta(length, replacements);
        var carets = new ArrayList<Range>(ranges.size());
        int shift = 0;
        for (var r : replacements) {
            int end = r.from() + shift + r.text().length();
            carets.add(Range.caret(end));
            shift += r.text().length() - (r.to() - r.from());
        }
        return new Edited(delta, of(carets, primary));
    }

    /** {@code text} typed at every selection, replacing what each selects. */
    public Edited type(int length, CharSequence text) {
        return replace(length, r -> text);
    }
}
