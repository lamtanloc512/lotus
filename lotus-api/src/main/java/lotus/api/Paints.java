package lotus.api;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Styles laid over ranges of an editor's text, over its highlighter's colours, as code editors colour names by what
 * a language server says they are. Where a paint lies, the style set in it wins and the highlighter's fills in what it
 * leaves unset; elsewhere the highlighter's colours stand. Value type: make it once per answer and hand the editor the
 * same instance each frame, since the editor finds a row's paints by halving.
 *
 * <p>Laws ({@code PaintsLawsTest}): the paints are sorted, not overlapping and not empty; {@link #between} gives
 * exactly the paints that reach into its range, in order.
 */
public final class Paints {

    /**
     * One painted range.
     *
     * @param start where it starts, an index in the text
     * @param end   where it ends
     * @param style what it sets
     */
    public record Paint(int start, int end, Style style) {
        public Paint {
            Objects.requireNonNull(style, "style");
            if (start < 0 || end < start) {
                throw new IllegalArgumentException("bad paint " + start + ".." + end);
            }
        }
    }

    /** No paint. */
    public static final Paints NONE = new Paints(new int[0], new int[0], new Style[0]);

    private final int[] starts;
    private final int[] ends;
    private final Style[] styles;

    private Paints(int[] starts, int[] ends, Style[] styles) {
        this.starts = starts;
        this.ends = ends;
        this.styles = styles;
    }

    /**
     * The paints of {@code ranges}, sorted by start: an empty range is dropped, and a range that overlaps one before
     * it keeps only its part after that one's end.
     */
    public static Paints of(List<Paint> ranges) {
        if (ranges.isEmpty()) {
            return NONE;
        }
        var sorted = new ArrayList<>(ranges);
        sorted.sort(Comparator.comparingInt(Paint::start));
        var s = new int[sorted.size()];
        var e = new int[sorted.size()];
        var st = new Style[sorted.size()];
        int n = 0;
        int reached = 0;
        for (var p : sorted) {
            int from = Math.max(p.start(), reached);
            if (p.end() <= from) {
                continue;
            }
            s[n] = from;
            e[n] = p.end();
            st[n] = p.style();
            reached = p.end();
            n++;
        }
        return n == 0 ? NONE : new Paints(Arrays.copyOf(s, n), Arrays.copyOf(e, n), Arrays.copyOf(st, n));
    }

    /** How many paints. */
    public int size() {
        return starts.length;
    }

    /** Whether there is none. */
    public boolean isEmpty() {
        return starts.length == 0;
    }

    /** Paint {@code i}, in order. */
    public Paint get(int i) {
        return new Paint(starts[i], ends[i], styles[i]);
    }

    /** The paints that reach into {@code from} to {@code to} (an empty range: none), in order. */
    public List<Paint> between(int from, int to) {
        if (to <= from || starts.length == 0) {
            return List.of();
        }
        int lo = 0;
        int hi = starts.length;
        while (lo < hi) { // the first paint that ends after from
            int mid = (lo + hi) >>> 1;
            if (ends[mid] <= from) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        var out = new ArrayList<Paint>();
        for (int i = lo; i < starts.length && starts[i] < to; i++) {
            out.add(get(i));
        }
        return out;
    }

    @Override
    public boolean equals(Object o) {
        return o == this || o instanceof Paints p && Arrays.equals(starts, p.starts) && Arrays.equals(ends, p.ends)
                && Arrays.equals(styles, p.styles);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(starts) * 31 + Arrays.hashCode(ends);
    }

    @Override
    public String toString() {
        return "Paints[" + starts.length + "]";
    }
}
