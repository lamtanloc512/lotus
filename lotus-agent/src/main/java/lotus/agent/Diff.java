package lotus.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Line diffs with Myers' algorithm (shortest edit script): what was removed, added and kept, with line
 * numbers on both sides, and hunks with context, as {@code git diff} shows them. Pure.
 *
 * <p>Laws ({@code DiffLawsTest}): the kept and removed lines are the old text, the kept and added lines the
 * new; a text against itself is all kept; the number of changed lines is the least possible (the two sizes
 * minus twice the longest common subsequence).
 */
public final class Diff {

    private Diff() {
    }

    /** What happened to a line. */
    public enum Kind {
        /** In both texts. */
        SAME,
        /** Only in the old text. */
        REMOVED,
        /** Only in the new text. */
        ADDED
    }

    /**
     * One line of a diff.
     *
     * @param kind    what happened to it
     * @param oldLine its number in the old text from 1, or 0 when added
     * @param newLine its number in the new text from 1, or 0 when removed
     * @param text    the line, without its line break
     */
    public record Line(Kind kind, int oldLine, int newLine, String text) {
        public Line {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(text, "text");
        }
    }

    /** A run of lines around changes, at most {@code context} kept lines either side of a change. */
    public record Hunk(int oldStart, int newStart, List<Line> lines) {
        public Hunk {
            lines = List.copyOf(lines);
        }
    }

    /** The lines of {@code text} ({@code \n} breaks; no lines for the empty text). */
    static List<String> split(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        var lines = new ArrayList<>(List.of(text.split("\n", -1)));
        if (text.endsWith("\n")) {
            lines.removeLast(); // the break ends the last line: no empty line after it
        }
        return lines;
    }

    /** The diff from {@code before} to {@code after}, line by line. */
    public static List<Line> lines(String before, String after) {
        var a = split(Objects.requireNonNull(before, "before"));
        var b = split(Objects.requireNonNull(after, "after"));
        return lines(a, b, Integer.MAX_VALUE);
    }

    /**
     * The diff from lines {@code a} to lines {@code b}, or {@code null} when it takes more than {@code limit} added
     * or removed lines (past the common head and tail): the search then stops, so its cost stays bounded.
     */
    static List<Line> lines(List<String> a, List<String> b, int limit) {
        // common head and tail first: cheap, and keeps the search small for typical edits
        int head = 0;
        while (head < a.size() && head < b.size() && a.get(head).equals(b.get(head))) {
            head++;
        }
        int tail = 0;
        while (tail < a.size() - head && tail < b.size() - head
                && a.get(a.size() - 1 - tail).equals(b.get(b.size() - 1 - tail))) {
            tail++;
        }
        var out = new ArrayList<Line>(a.size() + b.size());
        for (int i = 0; i < head; i++) {
            out.add(new Line(Kind.SAME, i + 1, i + 1, a.get(i)));
        }
        if (!myers(a.subList(head, a.size() - tail), b.subList(head, b.size() - tail), head, head, out, limit)) {
            return null;
        }
        for (int i = tail; i > 0; i--) {
            int ai = a.size() - i;
            int bi = b.size() - i;
            out.add(new Line(Kind.SAME, ai + 1, bi + 1, a.get(ai)));
        }
        return List.copyOf(out);
    }

    /** Myers' O(ND) greedy search with a recorded trace, then a walk back to the edit script. */
    private static boolean myers(List<String> a, List<String> b, int aOff, int bOff, List<Line> out, int limit) {
        int n = a.size();
        int m = b.size();
        int max = n + m;
        if (max == 0) {
            return true;
        }
        if (Math.abs(n - m) > limit) {
            return false;
        }
        int[] v = new int[2 * max + 2];
        var trace = new ArrayList<int[]>();
        int found = -1;
        search:
        for (int d = 0; d <= max; d++) {
            if (d > limit) {
                return false;
            }
            trace.add(v.clone());
            for (int k = -d; k <= d; k += 2) {
                int x = k == -d || (k != d && v[max + k - 1] < v[max + k + 1]) ? v[max + k + 1] : v[max + k - 1] + 1;
                int y = x - k;
                while (x < n && y < m && a.get(x).equals(b.get(y))) {
                    x++;
                    y++;
                }
                v[max + k] = x;
                if (x >= n && y >= m) {
                    found = d;
                    break search;
                }
            }
        }
        // walk back from (n, m) through the recorded frontiers
        var reversed = new ArrayList<Line>();
        int x = n;
        int y = m;
        for (int d = found; d >= 0; d--) {
            int[] vd = trace.get(d);
            int k = x - y;
            int prevK = d == 0 ? 0 : (k == -d || (k != d && vd[max + k - 1] < vd[max + k + 1]) ? k + 1 : k - 1);
            int prevX = d == 0 ? 0 : vd[max + prevK];
            int prevY = prevX - prevK;
            while (x > prevX && y > prevY) {
                x--;
                y--;
                reversed.add(new Line(Kind.SAME, aOff + x + 1, bOff + y + 1, a.get(x)));
            }
            if (d > 0) {
                if (x == prevX) {
                    y--;
                    reversed.add(new Line(Kind.ADDED, 0, bOff + y + 1, b.get(y)));
                } else {
                    x--;
                    reversed.add(new Line(Kind.REMOVED, aOff + x + 1, 0, a.get(x)));
                }
            }
        }
        for (int i = reversed.size() - 1; i >= 0; i--) {
            out.add(reversed.get(i));
        }
        return true;
    }

    /** The changes of {@code lines} grouped into hunks with {@code context} kept lines around each. */
    public static List<Hunk> hunks(List<Line> lines, int context) {
        var out = new ArrayList<Hunk>();
        int i = 0;
        int n = lines.size();
        while (i < n) {
            while (i < n && lines.get(i).kind() == Kind.SAME) {
                i++;
            }
            if (i >= n) {
                break;
            }
            int start = Math.max(0, i - context);
            int end = i;
            int quiet = 0;
            while (end < n && quiet <= 2 * context) {
                quiet = lines.get(end).kind() == Kind.SAME ? quiet + 1 : 0;
                end++;
            }
            end = Math.min(n, end - Math.max(0, quiet - context));
            var part = lines.subList(start, end);
            int oldStart = part.stream().filter(l -> l.oldLine() > 0).mapToInt(Line::oldLine).findFirst().orElse(0);
            int newStart = part.stream().filter(l -> l.newLine() > 0).mapToInt(Line::newLine).findFirst().orElse(0);
            out.add(new Hunk(oldStart, newStart, part));
            i = end;
        }
        return List.copyOf(out);
    }
}
