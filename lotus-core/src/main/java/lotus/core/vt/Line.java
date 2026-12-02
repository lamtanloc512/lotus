package lotus.core.vt;

import java.util.Arrays;

/**
 * One row of cells, as a reader sees it. A value: the interpreter writes into a row only while it builds
 * the next {@link Screen}, and only rows it created itself, so a row that two screens share never changes.
 * That also means a row that is the same object in two screens is the same row, which lets a renderer
 * skip the rows that did not change.
 *
 * <p>Rows in the scrollback keep the width they had when they scrolled off; a column past the end reads
 * as a blank cell.
 */
public final class Line {

    /** Text per cell: {@code null} is a blank, {@code ""} the second half of a wide character. */
    final String[] text;
    final long[] attrs;
    boolean wrapped;
    Object owner;

    Line(int cols, Object owner, long fill) {
        this.text = new String[cols];
        this.attrs = new long[cols];
        if (fill != 0) {
            Arrays.fill(attrs, fill);
        }
        this.owner = owner;
    }

    private Line(Line from, int cols, Object owner) {
        this.text = Arrays.copyOf(from.text, cols);
        this.attrs = Arrays.copyOf(from.attrs, cols);
        this.wrapped = from.wrapped;
        this.owner = owner;
        if (cols < from.text.length && "".equals(from.text[cols])) {
            text[cols - 1] = null;
        }
    }

    Line copy(Object owner) {
        return new Line(this, text.length, owner);
    }

    Line resized(int cols, Object owner) {
        return new Line(this, cols, owner);
    }

    public int cols() {
        return text.length;
    }

    /** The cell at {@code col}; a blank with the default look past the end. */
    public Cell cell(int col) {
        if (col < 0 || col >= text.length) {
            return Cell.BLANK;
        }
        String t = text[col];
        int width = t == null ? 1 : t.isEmpty() ? 0 : Widths.of(t.codePointAt(0)) == 2 ? 2 : 1;
        return new Cell(t == null ? " " : t, new Attrs(attrs[col]), width);
    }

    /** {@code true} if the text went on to the next row because it did not fit. */
    public boolean wrapped() {
        return wrapped;
    }

    /** The text of the row with trailing blanks removed. */
    public String text() {
        return stripped(fullText());
    }

    /** The text of the row, blanks included, as wide as the row. */
    public String fullText() {
        var sb = new StringBuilder(text.length);
        for (String t : text) {
            sb.append(t == null ? " " : t);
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
        for (int i = 0; i < text.length; i++) {
            if (text[i] != null || attrs[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private void blank(int col, long a) {
        text[col] = null;
        attrs[col] = a;
    }

    /** Blanks the half of a wide character that would be left alone if a write started at {@code col}. */
    private void splitBefore(int col, long a) {
        if (col > 0 && col < text.length && "".equals(text[col])) {
            blank(col - 1, a);
            blank(col, a);
        }
    }

    void put(int col, String s, int width, long a) {
        splitBefore(col, a);
        if (col + width < text.length && "".equals(text[col + width])) {
            blank(col + width, a);
        }
        text[col] = s.equals(" ") ? null : s;
        attrs[col] = a;
        if (width == 2) {
            text[col + 1] = "";
            attrs[col + 1] = a;
        }
    }

    void append(int col, String mark) {
        text[col] = (text[col] == null ? " " : text[col]) + mark;
    }

    /** Blanks {@code [from, to)} with {@code a} as the look of the blanks. */
    void clear(int from, int to, long a) {
        from = Math.max(0, from);
        to = Math.min(text.length, to);
        if (from >= to) {
            return;
        }
        splitBefore(from, a);
        if (to < text.length && "".equals(text[to])) {
            blank(to, a);
        }
        for (int i = from; i < to; i++) {
            blank(i, a);
        }
        if (from == 0 && to == text.length) {
            wrapped = false;
        }
    }

    void insertBlank(int col, int n, long a) {
        int cols = text.length;
        n = Math.min(n, cols - col);
        if (n <= 0) {
            return;
        }
        splitBefore(col, a);
        if (cols - n > col && "".equals(text[cols - n])) {
            blank(cols - n - 1, a);
        }
        System.arraycopy(text, col, text, col + n, cols - col - n);
        System.arraycopy(attrs, col, attrs, col + n, cols - col - n);
        for (int i = col; i < col + n; i++) {
            blank(i, a);
        }
    }

    void deleteChars(int col, int n, long a) {
        int cols = text.length;
        n = Math.min(n, cols - col);
        if (n <= 0) {
            return;
        }
        splitBefore(col, a);
        if (col + n < cols && "".equals(text[col + n])) {
            blank(col + n, a);
        }
        System.arraycopy(text, col + n, text, col, cols - col - n);
        System.arraycopy(attrs, col + n, attrs, col, cols - col - n);
        for (int i = cols - n; i < cols; i++) {
            blank(i, a);
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Line l && wrapped == l.wrapped && Arrays.equals(text, l.text)
                && Arrays.equals(attrs, l.attrs);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(text) * 31 + Arrays.hashCode(attrs);
    }

    @Override
    public String toString() {
        return "Line[" + text() + "]";
    }
}
