package lotus.core.vt;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Finding text in a terminal's whole text, the scrollback and then the screen, row by row. Pure.
 *
 * <p>Laws: a hit's cells read as the query (ignoring case when the query has no capital letter, as in smart case); the
 * hits in a span of rows are exactly the hits of the whole text in those rows, in reading order; stepping forward from
 * a hit and back again returns it; with at least one hit, stepping never comes back empty (it wraps around). A query
 * is matched within one row: text a row passed on to the next because it did not fit is not joined to it.
 */
public final class TermFind {

    private TermFind() {
    }

    /**
     * A hit: cells {@code from} up to, not including, {@code to} of {@code row}, a row of the whole text as
     * {@link TermCells.Spot} counts them, so a hit stays on its text while output pushes the scrollback on.
     */
    public record Hit(long row, int from, int to) implements Comparable<Hit> {
        public Hit {
            if (from < 0 || to <= from) {
                throw new IllegalArgumentException("A hit covers at least one cell: " + from + ".." + to);
            }
        }

        @Override
        public int compareTo(Hit o) {
            return row != o.row ? Long.compare(row, o.row) : Integer.compare(from, o.from);
        }
    }

    /**
     * Where a hit stands among all of them.
     *
     * @param index the hit's place, from 1; 0 when there is no hit to place
     * @param total how many hits the whole text holds, at most the limit counted to
     * @param more  whether there are more than {@code total}
     */
    public record Tally(int index, int total, boolean more) {
        /** No hit. */
        public static final Tally NONE = new Tally(0, 0, false);
    }

    /** Whether {@code query} matches with case: only when it holds a capital letter. */
    static boolean caseMatters(String query) {
        return query.codePoints().anyMatch(Character::isUpperCase);
    }

    /** The hits of {@code query} in rows {@code from} to {@code to} of the whole text, both included, in order. */
    public static List<Hit> within(Screen screen, String query, long from, long to) {
        Objects.requireNonNull(query, "query");
        var out = new ArrayList<Hit>();
        if (query.isEmpty()) {
            return out;
        }
        boolean exact = caseMatters(query);
        for (long row = Math.max(from, TermCells.first(screen)); row <= Math.min(to, TermCells.last(screen)); row++) {
            hits(TermCells.lineAt(screen, row), row, query, exact, out);
        }
        return out;
    }

    /** The hits on the rows a view {@code scroll} rows back shows. */
    public static List<Hit> shown(Screen screen, String query, int scroll) {
        long top = TermCells.absolute(screen, scroll, 0);
        return within(screen, query, top, top + screen.rows() - 1);
    }

    /**
     * The hit after {@code after} (before it, when {@code backward}), going round past either end; from the end of
     * the whole text when {@code after} is empty, so the first step forward finds the newest hit. Empty when the text
     * holds none.
     */
    public static Optional<Hit> step(Screen screen, String query, Optional<Hit> after, boolean backward) {
        if (query.isEmpty()) {
            return Optional.empty();
        }
        boolean exact = caseMatters(query);
        long first = TermCells.first(screen);
        long last = TermCells.last(screen);
        long rows = last - first + 1;
        var at = after.filter(h -> h.row() >= first && h.row() <= last);
        long start = at.map(Hit::row).orElse(backward ? last : first);
        var found = new ArrayList<Hit>();
        for (long i = 0; i <= rows; i++) {
            long row = first + Math.floorMod(start - first + (backward ? -i : i), rows);
            found.clear();
            hits(TermCells.lineAt(screen, row), row, query, exact, found);
            if (found.isEmpty()) {
                continue;
            }
            if (at.isEmpty() || i > 0 && i < rows) {
                return Optional.of(backward ? found.getLast() : found.getFirst());
            }
            var h = at.get();
            if (i == 0) {
                var pick = backward ? found.reversed().stream().filter(x -> x.from() < h.from()).findFirst()
                        : found.stream().filter(x -> x.from() > h.from()).findFirst();
                if (pick.isPresent()) {
                    return pick;
                }
            } else { // round again to the row it started on: the hits on the far side of the one held
                return Optional.of(backward ? found.getLast() : found.getFirst());
            }
        }
        return Optional.empty();
    }

    /** Where {@code hit} stands among the hits of {@code query}, counting up to {@code limit}. */
    public static Tally tally(Screen screen, String query, Optional<Hit> hit, int limit) {
        if (query.isEmpty()) {
            return Tally.NONE;
        }
        boolean exact = caseMatters(query);
        var found = new ArrayList<Hit>();
        int total = 0;
        int index = 0;
        boolean more = false;
        for (long row = TermCells.first(screen); row <= TermCells.last(screen); row++) {
            found.clear();
            hits(TermCells.lineAt(screen, row), row, query, exact, found);
            for (var h : found) {
                if (total == limit) {
                    more = true;
                    break;
                }
                total++;
                if (hit.filter(h::equals).isPresent()) {
                    index = total;
                }
            }
            if (more) {
                break;
            }
        }
        return new Tally(index, total, more);
    }

    /** Adds the hits of {@code query} in {@code line}, row {@code row}, to {@code out}. */
    private static void hits(Line line, long row, String query, boolean exact, List<Hit> out) {
        var text = new StringBuilder(line.cols());
        var column = new int[line.cols() * 2 + 2];
        for (int col = 0; col < line.cols(); col++) {
            int code = line.code(col);
            if (code == Line.TAIL) {
                continue;
            }
            int before = text.length();
            line.appendText(code, text);
            if (text.length() > column.length) {
                column = java.util.Arrays.copyOf(column, text.length() * 2);
            }
            for (int i = before; i < text.length(); i++) {
                column[i] = col;
            }
        }
        int n = text.length();
        var s = text.toString();
        int i = 0;
        while (i + query.length() <= n) {
            if (s.regionMatches(!exact, i, query, 0, query.length())) {
                int from = column[i];
                int lastCol = column[i + query.length() - 1];
                int to = lastCol + Math.max(1, line.widthAt(lastCol));
                out.add(new Hit(row, from, to));
                i += query.length();
            } else {
                i++;
            }
        }
    }
}
