package lotus.pad;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lotus.agent.Diff;

/**
 * The lines of one file's diff that the review shows around and between its hunks: each hunk with its context, the
 * lines the user unfolded, and a row for every run still hidden, which unfolds {@link #STEP} lines up, down or all.
 * Pure values and functions over indices into the file's whole line diff.
 *
 * <p>Laws: {@link #pieces} covers {@code [0, size)} once, in order, with every hunk's span as given; unfolding is a
 * union ({@link #reveal} is idempotent and commutative); unfolding every hidden span leaves nothing hidden.
 */
final class Unfold {

    /** How many lines one press on the up or down arrow unfolds. */
    static final int STEP = 20;

    private Unfold() {
    }

    /** The lines {@code [from, to)} of a file's line diff. */
    record Span(int from, int to) {
        Span {
            if (from < 0 || to < from) {
                throw new IllegalArgumentException("bad span " + from + ".." + to);
            }
        }

        int size() {
            return to - from;
        }

        /** The {@link #STEP} lines at this span's end, just above what follows it. */
        Span up() {
            return new Span(Math.max(from, to - STEP), to);
        }

        /** The {@link #STEP} lines at this span's start, just below what precedes it. */
        Span down() {
            return new Span(from, Math.min(to, from + STEP));
        }
    }

    /** What the review draws for a stretch of a file's lines. */
    sealed interface Piece permits Hunk, Shown, Hidden {
        Span span();
    }

    /** Hunk {@code index} of the list given to {@link #pieces}. */
    record Hunk(int index, Span span) implements Piece {
    }

    /** Lines between hunks that the user unfolded. */
    record Shown(Span span) implements Piece {
    }

    /**
     * Lines still folded away. {@code above} says something is drawn above them (so they unfold downwards),
     * {@code below} that something is drawn below them (so they unfold upwards).
     */
    record Hidden(Span span, boolean above, boolean below) implements Piece {
    }

    /** Where each hunk's lines sit in {@code lines}, the whole diff they are sub-lists of. */
    static List<Span> spans(List<Diff.Line> lines, List<Diff.Hunk> hunks) {
        var out = new ArrayList<Span>();
        int at = 0;
        for (var hunk : hunks) {
            if (hunk.lines().isEmpty()) {
                out.add(new Span(at, at));
                continue;
            }
            var first = hunk.lines().getFirst();
            int start = at;
            while (start < lines.size() && !lines.get(start).equals(first)) {
                start++;
            }
            start = Math.min(start, lines.size());
            int end = Math.min(lines.size(), start + hunk.lines().size());
            out.add(new Span(start, end));
            at = end;
        }
        return List.copyOf(out);
    }

    /** {@code revealed} with {@code more} added, as sorted spans that neither touch nor overlap. */
    static List<Span> reveal(List<Span> revealed, Span more) {
        var all = new ArrayList<>(revealed);
        all.add(more);
        all.sort(Comparator.comparingInt(Span::from));
        var out = new ArrayList<Span>();
        for (var s : all) {
            if (s.size() == 0) {
                continue;
            }
            if (!out.isEmpty() && out.getLast().to() >= s.from()) {
                var last = out.removeLast();
                out.add(new Span(last.from(), Math.max(last.to(), s.to())));
            } else {
                out.add(s);
            }
        }
        return List.copyOf(out);
    }

    /**
     * The pieces of a file of {@code size} diff lines whose hunks sit at {@code hunks} (in order, apart), with
     * {@code revealed} unfolded: every line once, in order.
     */
    static List<Piece> pieces(int size, List<Span> hunks, List<Span> revealed) {
        var out = new ArrayList<Piece>();
        int at = 0;
        for (int i = 0; i <= hunks.size(); i++) {
            int end = i < hunks.size() ? Math.max(at, Math.min(size, hunks.get(i).from())) : size;
            gap(out, at, end, size, revealed);
            if (i < hunks.size()) {
                var h = hunks.get(i);
                int to = Math.max(end, Math.min(size, h.to()));
                out.add(new Hunk(i, new Span(end, to)));
                at = to;
            }
        }
        return List.copyOf(out);
    }

    private static void gap(List<Piece> out, int from, int to, int size, List<Span> revealed) {
        int at = from;
        for (var r : revealed) {
            int a = Math.max(at, r.from());
            int b = Math.min(to, r.to());
            if (a >= b) {
                continue;
            }
            if (at < a) {
                out.add(new Hidden(new Span(at, a), at > 0, true));
            }
            out.add(new Shown(new Span(a, b)));
            at = b;
        }
        if (at < to) {
            out.add(new Hidden(new Span(at, to), at > 0, to < size));
        }
    }
}
