package lotus.core;

import java.util.Arrays;

/**
 * Line arithmetic over text with {@code \n} line breaks: where lines start, which line an index is on, and
 * display columns with tabs expanded. Value type: an index of line starts, built once per text.
 */
public final class Lines {

    /** Display columns one tab advances to the next multiple of. */
    public static final int TAB = lotus.api.Indent.TAB_COLUMNS;

    private final String text;
    private final int[] starts;

    private Lines(String text, int[] starts) {
        this.text = text;
        this.starts = starts;
    }

    /** The line index of {@code text}. O(length). */
    public static Lines of(String text) {
        var starts = new int[16];
        int n = 0;
        starts[n++] = 0;
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) {
            if (n == starts.length) {
                starts = Arrays.copyOf(starts, n * 2);
            }
            starts[n++] = i + 1;
        }
        return new Lines(text, Arrays.copyOf(starts, n));
    }

    /** The text this index describes. */
    public String text() {
        return text;
    }

    /** How many lines: one more than the number of line breaks. */
    public int count() {
        return starts.length;
    }

    /** Where line {@code line} (0-based) starts. */
    public int start(int line) {
        return starts[line];
    }

    /** Where line {@code line} ends, before its line break. */
    public int end(int line) {
        return line + 1 < starts.length ? starts[line + 1] - 1 : text.length();
    }

    /** Line {@code line}'s text, without its line break. */
    public String line(int line) {
        return text.substring(start(line), end(line));
    }

    /** The line {@code index} is on. O(log lines). */
    public int lineOf(int index) {
        int i = Arrays.binarySearch(starts, Math.clamp(index, 0, text.length()));
        return i >= 0 ? i : -i - 2;
    }

    /** The display column of {@code index} on its line, tabs advancing to the next multiple of {@link #TAB}. */
    public int column(int index) {
        int line = lineOf(index);
        return column(line(line), index - start(line));
    }

    /** The index on line {@code line} nearest to display column {@code column}, on a character boundary. */
    public int index(int line, int column) {
        var s = line(line);
        int col = 0;
        int i = 0;
        for (int b : Graphemes.boundaries(s)) {
            if (b == 0) {
                continue;
            }
            int next = col + width(s, i, b, col);
            if (next > column) {
                // past the column: stop before this character unless the column is nearer its end
                return start(line) + (column - col > next - column ? b : i);
            }
            col = next;
            i = b;
        }
        return start(line) + s.length();
    }

    /** {@code s} with tabs expanded to spaces, as the editor shows it. */
    public static String expand(String s) {
        if (s.indexOf('\t') < 0) {
            return s;
        }
        var out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\t') {
                out.repeat(' ', TAB - out.length() % TAB);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** The index in {@code expand(s)} of index {@code i} of {@code s}. */
    public static int expandedIndex(String s, int i) {
        int out = 0;
        for (int k = 0; k < i; k++) {
            out += s.charAt(k) == '\t' ? TAB - out % TAB : 1;
        }
        return out;
    }

    /** The index in {@code s} of index {@code expanded} of {@code expand(s)}: inverse of {@link #expandedIndex}. */
    public static int rawIndex(String s, int expanded) {
        int out = 0;
        for (int k = 0; k < s.length(); k++) {
            int next = out + (s.charAt(k) == '\t' ? TAB - out % TAB : 1);
            if (next > expanded) {
                return expanded - out > next - expanded ? k + 1 : k;
            }
            out = next;
        }
        return s.length();
    }

    /** The display column at index {@code i} of line text {@code s}. */
    static int column(String s, int i) {
        int col = 0;
        int prev = 0;
        for (int b : Graphemes.boundaries(s)) {
            if (b == 0) {
                continue;
            }
            if (b > i) {
                break;
            }
            col += width(s, prev, b, col);
            prev = b;
        }
        return col;
    }

    /** How many display columns the character {@code s[from, to)} takes at column {@code col}. */
    private static int width(String s, int from, int to, int col) {
        return to - from == 1 && s.charAt(from) == '\t' ? TAB - col % TAB : 1;
    }
}
