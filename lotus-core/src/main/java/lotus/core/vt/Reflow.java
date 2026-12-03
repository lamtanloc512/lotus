package lotus.core.vt;

import java.util.ArrayList;
import java.util.List;

/**
 * Rows wrapped again at a new width, as modern terminals do on resize: rows that went on to the next one because
 * they did not fit ({@link Line#wrapped}) are joined into their logical line, and each logical line is cut again at
 * the new width. A wide character that does not fit at a row's end goes to the next row whole. Pure: it builds new
 * rows owned by {@code owner} and changes none it is given.
 *
 * <p>Laws (in {@code VtLawsTest}): the text of every logical line, read in order, is the same before and after (no
 * character is lost or reordered); wrapping back to the first width gives the first rows' text; the cursor stays
 * on the character it was on.
 */
final class Reflow {

    private Reflow() {
    }

    /**
     * The rows and where the cursor is in them.
     *
     * @param rows       the rows, oldest first
     * @param cursorRow  the cursor's row among them
     * @param cursorCol  its column
     * @param pending    whether it waits at the last column for the next character to wrap
     */
    record Rows(List<Line> rows, int cursorRow, int cursorCol, boolean pending) {
    }

    /** One logical line's cells, gathered from its rows. */
    private static final class Logical {
        int[] codes = new int[64];
        long[] attrs = new long[64];
        List<String> clusters = new ArrayList<>();
        String[] links = new String[64];
        int size;
        int cursor = -1;

        void add(int code, long attr, String link, Line from) {
            if (size == codes.length) {
                codes = java.util.Arrays.copyOf(codes, size * 2);
                attrs = java.util.Arrays.copyOf(attrs, size * 2);
                links = java.util.Arrays.copyOf(links, size * 2);
            }
            if (code <= -2) {
                clusters.add(from.clusters[-2 - code]);
                code = -2 - (clusters.size() - 1);
            }
            codes[size] = code;
            attrs[size] = attr;
            links[size] = link;
            size++;
        }
    }

    /**
     * Wraps {@code rows} again at {@code cols}. The cursor, at ({@code cursorRow}, {@code cursorCol}) among them, keeps
     * its character; past the text it keeps its distance from the line's start.
     */
    static Rows wrap(List<Line> rows, int cursorRow, int cursorCol, boolean pending, int cols, Object owner) {
        var lines = new ArrayList<Logical>();
        Logical current = null;
        for (int r = 0; r < rows.size(); r++) {
            var row = rows.get(r);
            if (current == null) {
                current = new Logical();
            }
            int take = row.wrapped ? (row.padded ? row.cols - 1 : row.cols) : row.used();
            if (r == cursorRow) {
                current.cursor = current.size + cursorCol + (pending ? 1 : 0);
                take = Math.max(take, Math.min(row.cols, cursorCol));
            }
            for (int c = 0; c < take; c++) {
                current.add(row.code(c), row.attr(c), row.link(c).orElse(null), row);
            }
            if (!row.wrapped || r == rows.size() - 1) {
                lines.add(current);
                current = null;
            }
        }
        var out = new ArrayList<Line>();
        int[] cursor = {-1, 0, 0};
        for (var logical : lines) {
            cut(logical, cols, owner, out, cursor);
        }
        if (cursor[0] < 0) {
            cursor[0] = Math.max(0, out.size() - 1);
        }
        return new Rows(out, cursor[0], cursor[1], cursor[2] == 1);
    }

    /** Appends the rows of {@code line} at {@code cols}; sets {@code cursor} (row, column, pending) if it is there. */
    private static void cut(Logical line, int cols, Object owner, List<Line> out, int[] cursor) {
        var row = new Line(cols, owner, 0);
        int col = 0;
        for (int i = 0; i < line.size; i++) {
            int code = line.codes[i];
            if (code == Line.TAIL) {
                continue;
            }
            boolean wide = i + 1 < line.size && line.codes[i + 1] == Line.TAIL;
            if (wide && cols < 2) {
                continue; // a wide character cannot show in one column, as when it is printed
            }
            int width = wide ? 2 : 1;
            if (col + width > cols) {
                row.wrapped = true;
                row.padded = col < cols;
                out.add(row);
                row = new Line(cols, owner, 0);
                col = 0;
            }
            if (i == line.cursor) {
                cursor[0] = out.size();
                cursor[1] = col;
                cursor[2] = 0;
            }
            if (code <= -2) {
                row.cps[col] = code;
                row.attrs[col] = line.attrs[i];
                String text = line.clusters.get(-2 - code);
                if (row.clusters == null) {
                    row.clusters = new String[4];
                } else if (row.clusterCount == row.clusters.length) {
                    row.clusters = java.util.Arrays.copyOf(row.clusters, row.clusterCount * 2);
                }
                row.clusters[row.clusterCount] = text;
                row.cps[col] = -2 - row.clusterCount++;
                if (width == 2) {
                    row.cps[col + 1] = Line.TAIL;
                    row.attrs[col + 1] = line.attrs[i];
                }
            } else if (wide && width == 2) {
                row.cps[col] = code;
                row.cps[col + 1] = Line.TAIL;
                row.attrs[col] = line.attrs[i];
                row.attrs[col + 1] = line.attrs[i];
            } else {
                row.cps[col] = code;
                row.attrs[col] = line.attrs[i];
            }
            if (line.links[i] != null) {
                row.link(col, width, line.links[i]);
            }
            col += width;
        }
        if (line.cursor >= line.size && line.cursor >= 0) {
            int extra = line.cursor - line.size; // past the text: keep the distance
            int at = col + extra;
            while (at > cols) {
                row.wrapped = true;
                out.add(row);
                row = new Line(cols, owner, 0);
                at -= cols;
            }
            cursor[0] = out.size();
            cursor[1] = Math.min(at, cols - 1);
            cursor[2] = at >= cols ? 1 : 0;
        }
        out.add(row);
    }
}
