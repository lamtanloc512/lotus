package lotus.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The display map (task 1.7), a value: which part of the text each row on screen shows, for soft wrap and
 * folds. It is a pure function of the line index, the folds and the wrap width; with neither, a row is a line
 * and every question is answered from the line index alone, so an editor that wraps nothing and folds nothing
 * pays nothing for it.
 *
 * <p>A folded line stays as its fold's header row; the lines after it, to the fold's last, have no rows. A wrapped
 * line is cut into rows of at most {@code wrap} display columns (tabs counted as {@link Lines} counts them), after
 * the last space that fits, or where the row is full when no space does; a character is never split, nor a row
 * left empty. A caret at the place a line is cut is on the row that begins there.
 *
 * <p>Laws ({@code DisplayMapLawsTest}): with no folds and no wrap, row {@code r} is line {@code r}; the rows of a
 * shown line, put together, are the line, and no row shows a hidden line; no row is wider than {@code wrap}
 * unless it holds one character; {@code rowOf} of a row's start is that row, and rows go down as offsets go up;
 * {@code offset(rowOf(o), column(o))} is {@code o}.
 */
public final class DisplayMap {

    /**
     * One row on screen.
     *
     * @param line  the text line it shows part of
     * @param start where its part begins, an offset in the text
     * @param end   where it ends: the next row's start on the same line, else the line's end
     */
    public record Row(int line, int start, int end) {
        /** Whether it is its line's first row, the one that shows the line number. */
        public boolean first(Lines lines) {
            return start == lines.start(line);
        }
    }

    /**
     * A folded range of lines: {@code header} stays, the lines after it to {@code last} are hidden.
     *
     * @param header the line that stays, with the fold's marker
     * @param last   the last hidden line
     */
    public record Fold(int header, int last) {
        public Fold {
            if (header < 0 || last <= header) {
                throw new IllegalArgumentException("bad fold " + header + ".." + last);
            }
        }
    }

    private final Lines lines;
    private final List<Fold> folds;
    private final int wrap;
    /** Each row's line and start, when the map is not the identity; null when it is. */
    private final int[] rowLine;
    private final int[] rowStart;
    /** Each line's first row (a hidden line: its header's), when not the identity. */
    private final int[] lineRow;

    private DisplayMap(Lines lines, List<Fold> folds, int wrap) {
        this.lines = lines;
        this.folds = folds;
        this.wrap = wrap;
        if (folds.isEmpty() && wrap <= 0) {
            rowLine = null;
            rowStart = null;
            lineRow = null;
            return;
        }
        boolean[] hidden = new boolean[lines.count()];
        for (var f : folds) {
            for (int l = f.header() + 1; l <= Math.min(f.last(), lines.count() - 1); l++) {
                hidden[l] = true;
            }
        }
        var rl = new IntList(lines.count());
        var rs = new IntList(lines.count());
        lineRow = new int[lines.count()];
        for (int l = 0; l < lines.count(); l++) {
            if (hidden[l]) {
                lineRow[l] = rl.size() - 1;
                continue;
            }
            lineRow[l] = rl.size();
            int start = lines.start(l);
            if (wrap <= 0) {
                rl.add(l);
                rs.add(start);
                continue;
            }
            for (int cut : cuts(lines.line(l), wrap)) {
                rl.add(l);
                rs.add(start + cut);
            }
        }
        rowLine = rl.toArray();
        rowStart = rs.toArray();
    }

    /**
     * The display map of {@code lines} with {@code folds} closed, wrapped at {@code wrap} display columns (0 or
     * less: not wrapped). Folds that reach past the last line stop there; a fold on a hidden line hides nothing
     * more than the fold around it.
     */
    public static DisplayMap of(Lines lines, List<Fold> folds, int wrap) {
        Objects.requireNonNull(lines, "lines");
        var kept = folds.stream().filter(f -> f.header() < lines.count() - 1).sorted(
                java.util.Comparator.comparingInt(Fold::header)).toList();
        return new DisplayMap(lines, kept, wrap);
    }

    /** The maps made last, by text (the same instance), folds and wrap: making one that wraps reads every line. */
    private static final java.util.Map<Object, DisplayMap> MADE = new java.util.LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<Object, DisplayMap> eldest) {
            return size() > 8;
        }
    };

    private record Key(Object text, List<Fold> folds, int wrap) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && k.text == text && k.folds.equals(folds) && k.wrap == wrap;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(text) * 31 + folds.hashCode() * 7 + wrap;
        }
    }

    /** As {@link #of(Lines, List, int)}, remembering the last few made, since a frame asks for one many times. */
    static DisplayMap cached(Lines lines, List<Fold> folds, int wrap) {
        if (folds.isEmpty() && wrap <= 0) {
            return of(lines);
        }
        var key = new Key(lines.text(), List.copyOf(folds), wrap);
        synchronized (MADE) {
            var map = MADE.get(key);
            if (map == null) {
                map = of(lines, folds, wrap);
                MADE.put(key, map);
            }
            return map;
        }
    }

    /** One row per line. */
    public static DisplayMap of(Lines lines) {
        return new DisplayMap(lines, List.of(), 0);
    }

    /** Where a line of text {@code s} is cut into rows of at most {@code wrap} columns: the rows' starts, 0 first. */
    static int[] cuts(String s, int wrap) {
        var out = new IntList(1);
        out.add(0);
        int rowStart = 0;
        int col = 0; // columns since the line's start, as Lines counts them (tabs to the next stop)
        int rowCol = 0; // the column the row began at
        int space = -1; // the index after the last space in this row
        int spaceCol = 0; // the column at it
        int prev = 0;
        for (int b : Graphemes.boundaries(s)) {
            if (b == 0) {
                continue;
            }
            int width = b - prev == 1 && s.charAt(prev) == '\t' ? Lines.TAB - col % Lines.TAB : 1;
            while (col + width - rowCol > wrap && prev > rowStart) { // this character does not fit: a new row
                boolean atSpace = space > rowStart && space <= prev; // after a space, else where full
                int cut = atSpace ? space : prev;
                out.add(cut);
                rowStart = cut;
                rowCol = atSpace ? spaceCol : col;
                space = -1;
            }
            col += width;
            if (Character.isWhitespace(s.charAt(prev))) {
                space = b;
                spaceCol = col;
            }
            prev = b;
        }
        return out.toArray();
    }

    /** The line index it maps. */
    public Lines lines() {
        return lines;
    }

    /** The folds it hides, sorted by header. */
    public List<Fold> folds() {
        return folds;
    }

    /** The wrap width in display columns; 0 when it does not wrap. */
    public int wrap() {
        return Math.max(0, wrap);
    }

    /** Whether a row is a line. */
    public boolean identity() {
        return rowLine == null;
    }

    /** How many rows. */
    public int rows() {
        return rowLine == null ? lines.count() : rowLine.length;
    }

    /** Row {@code r}. */
    public Row row(int r) {
        if (rowLine == null) {
            return new Row(r, lines.start(r), lines.end(r));
        }
        int line = rowLine[r];
        int end = r + 1 < rowLine.length && rowLine[r + 1] == line ? rowStart[r + 1] : lines.end(line);
        return new Row(line, rowStart[r], end);
    }

    /** Whether line {@code line} is hidden in a fold. */
    public boolean hidden(int line) {
        if (rowLine == null) {
            return false;
        }
        int r = lineRow[line];
        return rowLine[r] != line;
    }

    /** The first row of line {@code line}; for a hidden line, its fold header's row. */
    public int firstRow(int line) {
        return lineRow == null ? line : lineRow[line];
    }

    /** The row a caret at {@code offset} is drawn on; in a hidden line, its fold header's last row. */
    public int rowOf(int offset) {
        int line = lines.lineOf(offset);
        if (rowLine == null) {
            return line;
        }
        int r = lineRow[line];
        if (rowLine[r] != line) {
            return r;
        }
        while (r + 1 < rowLine.length && rowLine[r + 1] == line && rowStart[r + 1] <= offset) {
            r++;
        }
        return r;
    }

    /** The display column of {@code offset} on its row: 0 at the row's start. */
    public int column(int offset) {
        var row = row(rowOf(offset));
        int line = row.line();
        var s = lines.line(line);
        int at = Math.clamp(offset - lines.start(line), 0, s.length());
        return Lines.column(s, at) - Lines.column(s, row.start() - lines.start(line));
    }

    /**
     * The offset on row {@code r} nearest to display column {@code column} of it, on a character boundary. On a
     * row that is not its line's last it stays before the row's end, which belongs to the next row.
     */
    public int offset(int r, int column) {
        var row = row(r);
        var s = lines.line(row.line());
        int base = lines.start(row.line());
        int from = row.start() - base;
        int to = row.end() - base;
        boolean last = row.end() == lines.end(row.line());
        int origin = Lines.column(s, from);
        int best = from;
        int distance = Math.abs(column);
        int col = origin;
        int prev = from;
        for (int b : Graphemes.boundaries(s)) {
            if (b <= from) {
                continue;
            }
            if (b > to || (b == to && !last)) {
                break;
            }
            col += b - prev == 1 && s.charAt(prev) == '\t' ? Lines.TAB - col % Lines.TAB : 1;
            prev = b;
            int d = Math.abs(col - origin - column);
            if (d < distance) { // a tie keeps the earlier place
                best = b;
                distance = d;
            } else if (col - origin > column) {
                break;
            }
        }
        return base + best;
    }

    /** The row {@code n} rows below row {@code r} (above when negative), kept on the map. */
    public int move(int r, int n) {
        return Math.clamp((long) r + n, 0, rows() - 1);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof DisplayMap d && d.lines.text().equals(lines.text()) && d.folds.equals(folds)
                && d.wrap() == wrap();
    }

    @Override
    public int hashCode() {
        return Objects.hash(folds, wrap());
    }

    @Override
    public String toString() {
        return "DisplayMap[rows=" + rows() + ", folds=" + folds + ", wrap=" + wrap() + "]";
    }

    /** A growing list of ints. */
    private static final class IntList {
        private int[] items;
        private int size;

        IntList(int capacity) {
            items = new int[Math.max(4, capacity)];
        }

        void add(int v) {
            if (size == items.length) {
                items = Arrays.copyOf(items, items.length * 2);
            }
            items[size++] = v;
        }

        int size() {
            return size;
        }

        int[] toArray() {
            return Arrays.copyOf(items, size);
        }
    }

    /** For the laws: every row, in order. */
    List<Row> all() {
        var out = new ArrayList<Row>(rows());
        for (int r = 0; r < rows(); r++) {
            out.add(row(r));
        }
        return out;
    }
}
