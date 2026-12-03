package lotus.core.vt;

import java.util.Arrays;

/**
 * One row of cells, as a reader sees it. A value: the interpreter writes into a row only while it builds
 * the next {@link Screen}, and only rows it created itself, so a row that two screens share never changes.
 * That also means a row that is the same object in two screens is the same row, which lets a renderer
 * skip the rows that did not change.
 *
 * <p>Storage is flat, never an object per cell: a code per cell ({@code 0} a blank, {@link #TAIL} the second
 * half of a wide character, a code point, or {@code -2 - i} for cluster {@code i}, a character with marks
 * after it) and its look as an {@link Attrs} {@code long}. A row that scrolls into the scrollback is
 * {@linkplain #frozen() frozen}: its trailing blanks are cut and a row with no look keeps no looks at all,
 * so a short line of plain text costs about four bytes a character.
 *
 * <p>Rows in the scrollback keep the width they had when they scrolled off; a column past the end reads
 * as a blank cell.
 */
public final class Line {

    /** The second half of a wide character. */
    static final int TAIL = -1;
    private static final int BLANK = 0;

    /** Cell codes; shorter than {@link #cols} only in a frozen row, the rest being blanks. */
    int[] cps;
    /** Each cell's look; {@code null} when every cell has none (frozen rows only). */
    long[] attrs;
    /** Characters with marks: cell code {@code -2 - i} is {@code clusters[i]}; {@code null} when there are none. */
    String[] clusters;
    int clusterCount;
    final int cols;
    boolean wrapped;
    /** Each cell's hyperlink (OSC 8) as {@code 1 + } an index into {@link #uris}, 0 for none; {@code null} when none. */
    int[] links;
    String[] uris;
    int uriCount;
    /** The last cell is a blank left because a wide character did not fit there and went to the next row. */
    boolean padded;
    Object owner;

    Line(int cols, Object owner, long fill) {
        this.cols = cols;
        this.cps = new int[cols];
        this.attrs = new long[cols];
        if (fill != 0) {
            Arrays.fill(attrs, fill);
        }
        this.owner = owner;
    }

    private Line(Line from, int cols, Object owner) {
        this.cols = cols;
        this.cps = Arrays.copyOf(from.cps, cols);
        this.attrs = from.attrs == null ? new long[cols] : Arrays.copyOf(from.attrs, cols);
        this.clusters = from.clusters == null ? null : from.clusters.clone();
        this.clusterCount = from.clusterCount;
        this.wrapped = from.wrapped;
        this.padded = from.padded && cols == from.cols;
        if (from.links != null) {
            this.links = Arrays.copyOf(from.links, cols);
            this.uris = from.uris.clone();
            this.uriCount = from.uriCount;
        }
        this.owner = owner;
        if (cols < from.cps.length && from.cps[cols] == TAIL) {
            cps[cols - 1] = BLANK;
        }
        if (clusterCount > 2 * cols + 8) {
            compactClusters();
        }
    }

    private Line(int cols, int[] cps, long[] attrs, String[] clusters, int clusterCount, boolean wrapped) {
        this.cols = cols;
        this.cps = cps;
        this.attrs = attrs;
        this.clusters = clusters;
        this.clusterCount = clusterCount;
        this.wrapped = wrapped;
    }

    Line copy(Object owner) {
        return new Line(this, cols, owner);
    }

    Line resized(int cols, Object owner) {
        return new Line(this, cols, owner);
    }

    /**
     * This row as the scrollback keeps it: trailing blanks with no look cut, no look array when no cell has one,
     * only the clusters still used. Owned by nobody, so it is never written again.
     */
    Line frozen() {
        int end = cps.length;
        while (end > 0 && cps[end - 1] == BLANK && attr(end - 1) == 0) {
            end--;
        }
        long[] looks = null;
        if (attrs != null) {
            for (int i = 0; i < end; i++) {
                if (attrs[i] != 0) {
                    looks = Arrays.copyOf(attrs, end);
                    break;
                }
            }
        }
        int[] codes = Arrays.copyOf(cps, end);
        String[] kept = null;
        int count = 0;
        for (int i = 0; i < end; i++) {
            if (codes[i] <= -2) {
                if (kept == null) {
                    kept = new String[4];
                }
                if (count == kept.length) {
                    kept = Arrays.copyOf(kept, count * 2);
                }
                kept[count] = clusters[-2 - codes[i]];
                codes[i] = -2 - count++;
            }
        }
        var frozen = new Line(cols, codes, looks, kept == null ? null : Arrays.copyOf(kept, count), count, wrapped);
        frozen.padded = padded;
        if (links != null) {
            for (int i = 0; i < Math.min(end, links.length); i++) {
                if (links[i] != 0) {
                    frozen.links = Arrays.copyOf(links, end);
                    frozen.uris = Arrays.copyOf(uris, uriCount);
                    frozen.uriCount = uriCount;
                    break;
                }
            }
        }
        return frozen;
    }

    public int cols() {
        return cols;
    }

    /** The raw code of cell {@code col}: 0 blank, {@link #TAIL}, a code point, or a cluster's {@code -2 - i}. */
    int code(int col) {
        return col >= 0 && col < cps.length ? cps[col] : BLANK;
    }

    /** The look of cell {@code col}, as bits. */
    long attr(int col) {
        return attrs == null || col < 0 || col >= attrs.length ? 0 : attrs[col];
    }

    /** The text of a cell's code: a blank is a space, the tail of a wide character is empty. */
    String textOf(int code) {
        if (code == BLANK) {
            return " ";
        }
        if (code == TAIL) {
            return "";
        }
        if (code <= -2) {
            return clusters[-2 - code];
        }
        return Character.toString(code);
    }

    /** Appends the text of a cell's code to {@code out}. */
    void appendText(int code, StringBuilder out) {
        if (code == BLANK) {
            out.append(' ');
        } else if (code > 0) {
            out.appendCodePoint(code);
        } else if (code <= -2) {
            out.append(clusters[-2 - code]);
        }
    }

    /**
     * The cells the character at {@code col} takes: 0 for the second half of a wide one, 2 for a wide one (East Asian
     * wide, emoji, or a character an emoji selector widened), whose second cell is always its tail, else 1.
     */
    int widthAt(int col) {
        int code = code(col);
        if (code == TAIL) {
            return 0;
        }
        return code(col + 1) == TAIL && col + 1 < cols ? 2 : 1;
    }

    /** The cell at {@code col}; a blank with the default look past the end. */
    public Cell cell(int col) {
        if (col < 0 || col >= cols) {
            return Cell.BLANK;
        }
        int code = code(col);
        long a = attr(col);
        if (code == BLANK && a == 0) {
            return Cell.BLANK;
        }
        return new Cell(textOf(code), new Attrs(a), widthAt(col));
    }

    /** The hyperlink (OSC 8) of cell {@code col}, if the program gave it one. */
    public java.util.Optional<String> link(int col) {
        int i = links == null || col < 0 || col >= links.length ? 0 : links[col];
        return i == 0 ? java.util.Optional.empty() : java.util.Optional.of(uris[i - 1]);
    }

    /** Gives cells {@code [col, col + width)} the hyperlink {@code uri}, or none. */
    void link(int col, int width, String uri) {
        if (uri == null && links == null) {
            return;
        }
        if (links == null) {
            links = new int[cps.length];
            uris = new String[2];
        }
        int index = 0;
        if (uri != null) {
            for (int i = 0; i < uriCount && index == 0; i++) {
                if (uris[i].equals(uri)) {
                    index = i + 1;
                }
            }
            if (index == 0) {
                if (uriCount == uris.length) {
                    uris = Arrays.copyOf(uris, uriCount * 2);
                }
                uris[uriCount++] = uri;
                index = uriCount;
            }
        }
        for (int i = col; i < Math.min(col + width, links.length); i++) {
            links[i] = index;
        }
    }

    /** {@code true} if the text went on to the next row because it did not fit. */
    public boolean wrapped() {
        return wrapped;
    }

    /** The text of the row with trailing blanks removed. */
    public String text() {
        return stripped(fullText());
    }

    /** The text of the row, blanks included, as wide as the row (less a blank a wide character left at its end). */
    public String fullText() {
        var sb = new StringBuilder(cols);
        for (int i = 0, end = padded && wrapped ? cols - 1 : cols; i < end; i++) {
            appendText(code(i), sb);
        }
        return sb.toString();
    }

    static String stripped(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == ' ') {
            end--;
        }
        return s.substring(0, end);
    }

    boolean isBlank() {
        for (int i = 0; i < cps.length; i++) {
            if (cps[i] != BLANK || attr(i) != 0) {
                return false;
            }
        }
        return true;
    }

    /** The cells up to the last one that is not a blank with no look. */
    int used() {
        int end = cps.length;
        while (end > 0 && cps[end - 1] == BLANK && attr(end - 1) == 0) {
            end--;
        }
        return end;
    }

    private void blank(int col, long a) {
        cps[col] = BLANK;
        attrs[col] = a;
        if (links != null) {
            links[col] = 0;
        }
    }

    private boolean tail(int col) {
        return col >= 0 && col < cps.length && cps[col] == TAIL;
    }

    /** Blanks the half of a wide character that would be left alone if a write started at {@code col}. */
    private void splitBefore(int col, long a) {
        if (col > 0 && col < cps.length && cps[col] == TAIL) {
            blank(col - 1, a);
            blank(col, a);
        }
    }

    /** Writes code point {@code cp} ({@code width} 1 or 2 cells) at {@code col} with look {@code a}. */
    void put(int col, int cp, int width, long a) {
        if (col + width >= cols) {
            padded = false;
        }
        splitBefore(col, a);
        if (tail(col + width)) {
            blank(col + width, a);
        }
        cps[col] = cp == ' ' ? BLANK : cp;
        attrs[col] = a;
        if (width == 2) {
            cps[col + 1] = TAIL;
            attrs[col + 1] = a;
        }
    }

    /** {@code true} if cell {@code col} is the second half of a wide character. */
    boolean isTail(int col) {
        return tail(col);
    }

    /** Adds the mark {@code mark} to the character at {@code col}. */
    void append(int col, int mark) {
        int code = cps[col];
        var sb = new StringBuilder(8);
        if (code == BLANK) {
            sb.append(' ');
        } else if (code > 0) {
            sb.appendCodePoint(code);
        } else if (code <= -2) {
            sb.append(clusters[-2 - code]);
        }
        if (sb.length() >= 64) {
            return; // a cell takes so many marks and no more: a stream of them cannot grow a row without end
        }
        sb.appendCodePoint(mark);
        if (clusters == null) {
            clusters = new String[4];
        } else if (clusterCount == clusters.length) {
            clusters = Arrays.copyOf(clusters, clusterCount * 2);
        }
        clusters[clusterCount] = sb.toString();
        cps[col] = -2 - clusterCount++;
        if (clusterCount > 2 * cols + 8) {
            compactClusters();
        }
    }

    /** Keeps only the clusters a cell still names. */
    private void compactClusters() {
        var kept = new String[Math.max(4, cols)];
        int count = 0;
        for (int i = 0; i < cps.length; i++) {
            if (cps[i] <= -2) {
                kept[count] = clusters[-2 - cps[i]];
                cps[i] = -2 - count++;
            }
        }
        clusters = kept;
        clusterCount = count;
    }

    /** Blanks {@code [from, to)} with {@code a} as the look of the blanks. */
    void clear(int from, int to, long a) {
        from = Math.max(0, from);
        to = Math.min(cols, to);
        if (from >= to) {
            return;
        }
        splitBefore(from, a);
        if (tail(to)) {
            blank(to, a);
        }
        for (int i = from; i < to; i++) {
            blank(i, a);
        }
        if (to == cols) {
            padded = false;
        }
        if (from == 0 && to == cols) {
            wrapped = false;
        }
    }

    void insertBlank(int col, int n, long a) {
        padded = false;
        n = Math.min(n, cols - col);
        if (n <= 0) {
            return;
        }
        splitBefore(col, a);
        if (cols - n > col && cps[cols - n] == TAIL) {
            blank(cols - n - 1, a);
        }
        System.arraycopy(cps, col, cps, col + n, cols - col - n);
        System.arraycopy(attrs, col, attrs, col + n, cols - col - n);
        if (links != null) {
            System.arraycopy(links, col, links, col + n, cols - col - n);
        }
        for (int i = col; i < col + n; i++) {
            blank(i, a);
        }
    }

    void deleteChars(int col, int n, long a) {
        padded = false;
        n = Math.min(n, cols - col);
        if (n <= 0) {
            return;
        }
        splitBefore(col, a);
        if (col + n < cols && cps[col + n] == TAIL) {
            blank(col + n, a);
        }
        System.arraycopy(cps, col + n, cps, col, cols - col - n);
        System.arraycopy(attrs, col + n, attrs, col, cols - col - n);
        if (links != null) {
            System.arraycopy(links, col + n, links, col, cols - col - n);
        }
        for (int i = cols - n; i < cols; i++) {
            blank(i, a);
        }
    }

    /** This row, blank: every cell empty with look {@code fill}, not wrapped. Owned rows only, to reuse them. */
    Line reset(long fill) {
        Arrays.fill(cps, BLANK);
        Arrays.fill(attrs, fill);
        clusters = null;
        clusterCount = 0;
        wrapped = false;
        padded = false;
        links = null;
        uris = null;
        uriCount = 0;
        return this;
    }

    /** Fills every cell with {@code cp} (DECALN). */
    void fill(int cp) {
        Arrays.fill(cps, cp);
    }

    /** Equal rows read the same: the same width, cells, looks and wrap, however each is stored. */
    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Line l) || l.cols != cols || l.wrapped != wrapped || l.padded != padded) {
            return false;
        }
        for (int i = 0; i < cols; i++) {
            int a = code(i);
            int b = l.code(i);
            if (a != b && (a > -2 || b > -2 || !textOf(a).equals(l.textOf(b)))) {
                return false;
            }
            if (attr(i) != l.attr(i) || !link(i).equals(l.link(i))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        int h = cols * 31 + (wrapped ? 1 : 0);
        int end = used();
        for (int i = 0; i < end; i++) {
            int c = code(i);
            h = h * 31 + (c <= -2 ? textOf(c).hashCode() : c);
            h = h * 31 + Long.hashCode(attr(i));
        }
        return h;
    }

    @Override
    public String toString() {
        return "Line[" + text() + "]";
    }
}
