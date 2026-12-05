package lotus.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import lotus.api.Highlighter.Token;
import lotus.api.Style;

/**
 * Styled runs of a row laid over one another, pure: what an editor draws once a language server's paints
 * ({@link lotus.api.Paints}) and its inlays ({@link lotus.api.Inlay}) lie over its highlighter's colours.
 *
 * <p>Laws ({@code RunsLawsTest}): the runs given back are sorted, not overlapping and not empty; at every index
 * the style is the top run's when one lies there (laid over the base run's when combining), else the base run's,
 * else none; with no top run the base runs come back as they were.
 */
final class Runs {

    private Runs() {
    }

    /**
     * {@code top} laid over {@code base}, both sorted and not overlapping. Where a top run lies, its style is the one
     * drawn: the base run's with the top's laid over it ({@link Style#combine}) when {@code combine}, else the top's
     * alone.
     */
    static List<Token> over(List<Token> base, List<Token> top, boolean combine) {
        if (top.isEmpty()) {
            return base;
        }
        var points = new int[(base.size() + top.size()) * 2];
        int n = 0;
        for (var t : base) {
            points[n++] = t.start();
            points[n++] = t.end();
        }
        for (var t : top) {
            points[n++] = t.start();
            points[n++] = t.end();
        }
        Arrays.sort(points);
        var out = new ArrayList<Token>(base.size() + top.size() * 2);
        int b = 0;
        int t = 0;
        for (int k = 0; k + 1 < n; k++) {
            int from = points[k];
            int to = points[k + 1];
            if (to <= from) {
                continue;
            }
            while (b < base.size() && base.get(b).end() <= from) {
                b++;
            }
            while (t < top.size() && top.get(t).end() <= from) {
                t++;
            }
            Style under = b < base.size() && base.get(b).start() <= from ? base.get(b).style() : null;
            Style over = t < top.size() && top.get(t).start() <= from ? top.get(t).style() : null;
            Style style = over == null ? under : combine && under != null ? under.combine(over) : over;
            if (style == null) {
                continue;
            }
            var last = out.isEmpty() ? null : out.getLast();
            if (last != null && last.end() == from && last.style() == style) {
                out.set(out.size() - 1, new Token(last.start(), to, style));
            } else {
                out.add(new Token(from, to, style));
            }
        }
        return out;
    }
}
