package lotus.core.vt;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Cells;

/**
 * A terminal's screen as a grid's {@link Cells}: the rows on view (the screen, or older ones from the scrollback),
 * each cell's colours resolved through a {@link Palette}, a selection drawn over them and the cursor. Pure.
 */
public final class TermCells {

    private TermCells() {
    }

    /**
     * The colours a terminal is drawn in: its own foreground and background, the 16 ANSI colours (the 240 others
     * of the 256 are the xterm cube and greys), the cursor and the selection. A value; it belongs to the theme.
     *
     * @param foreground the default text colour
     * @param background the default cell colour
     * @param ansi       black, red, green, yellow, blue, magenta, cyan, white, then their bright forms
     * @param cursor     the cursor's colour
     * @param selection  a selected cell's background
     * @param contrast   the least contrast text keeps with its cell, in {@code measure}'s scale (1 for a WCAG ratio,
     *                   or 0 for APCA, changes no colour; VS Code's {@code minimumContrastRatio}, 4.5 by default, the
     *                   WCAG AA level): a program's colours that do not reach it are moved toward black or white
     *                   until they do, so a light theme's white text on its yellow still reads
     * @param measure    how contrast is measured
     */
    public record Palette(lotus.api.Color foreground, lotus.api.Color background, List<lotus.api.Color> ansi,
                          lotus.api.Color cursor, lotus.api.Color selection, double contrast, Measure measure) {

        /** The ratio VS Code keeps by default. */
        public static final double CONTRAST = 4.5;

        /** A palette that keeps {@link #CONTRAST}. */
        public Palette(lotus.api.Color foreground, lotus.api.Color background, List<lotus.api.Color> ansi,
                       lotus.api.Color cursor, lotus.api.Color selection) {
            this(foreground, background, ansi, cursor, selection, CONTRAST);
        }

        /** A palette that keeps the WCAG ratio {@code contrast}. */
        public Palette(lotus.api.Color foreground, lotus.api.Color background, List<lotus.api.Color> ansi,
                       lotus.api.Color cursor, lotus.api.Color selection, double contrast) {
            this(foreground, background, ansi, cursor, selection, contrast, Measure.WCAG);
        }

        /**
         * @throws IllegalArgumentException unless there are 16 ANSI colours
         */
        public Palette {
            Objects.requireNonNull(foreground, "foreground");
            Objects.requireNonNull(background, "background");
            Objects.requireNonNull(cursor, "cursor");
            Objects.requireNonNull(selection, "selection");
            Objects.requireNonNull(measure, "measure");
            ansi = List.copyOf(ansi);
            if (ansi.size() != 16) {
                throw new IllegalArgumentException("A palette has 16 ANSI colours, not " + ansi.size());
            }
        }

        /** This palette keeping {@code least} in {@code by}'s scale. */
        public Palette contrast(double least, Measure by) {
            return new Palette(foreground, background, ansi, cursor, selection, least, by);
        }

        /** The colour of palette entry {@code index}, 0 to 255. */
        public lotus.api.Color indexed(int index) {
            if (index < 16) {
                return ansi.get(index);
            }
            if (index < 232) {
                int i = index - 16;
                return lotus.api.Color.rgb(level(i / 36), level(i / 6 % 6), level(i % 6));
            }
            int grey = 8 + (index - 232) * 10;
            return lotus.api.Color.rgb(grey, grey, grey);
        }

        private static int level(int step) {
            return step == 0 ? 0 : 55 + step * 40;
        }

        /** {@code c} in this palette, or {@code otherwise} for the default. */
        lotus.api.Color resolve(Color c, lotus.api.Color otherwise) {
            return switch (c) {
                case Color.Default _ -> otherwise;
                case Color.Indexed(var i) -> indexed(i);
                case Color.Rgb(var rgb) -> lotus.api.Color.hex(rgb);
            };
        }
    }

    /**
     * A place in the whole text: {@code row} counts every row the terminal ever showed, from its first (see
     * {@link Screen#scrolledOff()}), so it stays on its text while the view scrolls and while output pushes the
     * scrollback on, until the scrollback drops that row.
     */
    public record Spot(long row, int column) implements Comparable<Spot> {
        @Override
        public int compareTo(Spot o) {
            return row != o.row ? Long.compare(row, o.row) : Integer.compare(column, o.column);
        }
    }

    /**
     * Cells from {@code from} up to, not including, {@code to}, in reading order, whichever comes first.
     *
     * @param from where the selection began
     * @param to   where it reaches
     */
    public record Selection(Spot from, Spot to) {
        public Selection {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }

        Spot start() {
            return from.compareTo(to) <= 0 ? from : to;
        }

        Spot end() {
            return from.compareTo(to) <= 0 ? to : from;
        }

        /** Whether nothing is selected. */
        public boolean empty() {
            return from.equals(to);
        }

        boolean holds(long row, int column) {
            var at = new Spot(row, column);
            return at.compareTo(start()) >= 0 && at.compareTo(end()) < 0;
        }
    }

    /** The rows above the screen the view can go back: the scrollback's length. */
    public static int maxScroll(Screen screen) {
        return screen.scrollbackSize();
    }

    /** The row of the whole text shown at row {@code row} of the view, {@code scroll} rows back. */
    public static long absolute(Screen screen, int scroll, int row) {
        return screen.scrolledOff() - clamp(screen, scroll) + row;
    }

    /** The row of the whole text that is the oldest the scrollback keeps. */
    static long first(Screen screen) {
        return screen.scrolledOff() - screen.scrollbackSize();
    }

    /** The row of the whole text that is the screen's last. */
    static long last(Screen screen) {
        return screen.scrolledOff() + screen.rows() - 1;
    }

    private static int clamp(Screen screen, int scroll) {
        return Math.max(0, Math.min(scroll, screen.scrollbackSize()));
    }

    private static final Line NOTHING = new Line(1, null, 0);

    /** Line {@code row} of the whole text: the scrollback's, then the screen's; a blank row past either end. */
    static Line lineAt(Screen screen, long row) {
        long i = row - first(screen);
        int back = screen.scrollbackSize();
        if (i < 0 || i >= back + screen.rows()) {
            return NOTHING;
        }
        return i < back ? screen.scrollbackLine((int) i) : screen.line((int) i - back);
    }

    /**
     * The view of {@code screen}, {@code scroll} rows back into the scrollback (clamped), with {@code selection}
     * over it. The cursor shows at the bottom of the scrollback only, when the program shows it; while the grid is
     * not {@code focused} it is the cell's outline, so the eye finds the focused terminal.
     */
    public static Cells of(Screen screen, Palette palette, int scroll, Optional<Selection> selection,
                           boolean focused) {
        return of(screen, palette, scroll, selection, focused, Cells.Cursor.Shape.BLOCK);
    }

    /**
     * {@link #of(Screen, Palette, int, Optional, boolean)} with the cursor drawn as {@code shape} until the program
     * sets a shape of its own (DECSCUSR; its 0 gives {@code shape} back).
     */
    public static Cells of(Screen screen, Palette palette, int scroll, Optional<Selection> selection,
                           boolean focused, Cells.Cursor.Shape shape) {
        int back = clamp(screen, scroll);
        boolean reverse = screen.mode(Mode.REVERSE_VIDEO);
        var lines = new ArrayList<Cells.Line>(screen.rows());
        var selected = selection.filter(s -> !s.empty());
        synchronized (MEMO) {
            MEMO.begin(palette, reverse, screen.cols());
            for (int r = 0; r < screen.rows(); r++) {
                long row = absolute(screen, back, r);
                var line = lineAt(screen, row);
                boolean touched = selected.isPresent() && row >= selected.get().start().row()
                        && row <= selected.get().end().row();
                if (touched) {
                    lines.add(line(line, screen.cols(), palette, reverse, selected, row));
                } else {
                    var known = MEMO.get(line);
                    if (known == null) {
                        known = line(line, screen.cols(), palette, reverse, Optional.empty(), row);
                        MEMO.put(line, known);
                    }
                    lines.add(known);
                }
            }
        }
        while (!lines.isEmpty() && lines.getLast().runs().isEmpty()) {
            lines.removeLast();
        }
        var c = screen.cursor();
        Optional<Cells.Cursor> cursor = Optional.empty();
        if (back == 0 && c.visible() && screen.mode(Mode.CURSOR_VISIBLE) && c.row() < screen.rows()) {
            var drawn = !focused ? Cells.Cursor.Shape.HOLLOW : screen.cursorStyle == 0 ? shape : switch (c.shape()) {
                case BLOCK -> Cells.Cursor.Shape.BLOCK;
                case BAR -> Cells.Cursor.Shape.BAR;
                case UNDERLINE -> Cells.Cursor.Shape.UNDERLINE;
            };
            cursor = Optional.of(new Cells.Cursor(c.row(), Math.min(c.col(), screen.cols() - 1), drawn,
                    palette.cursor()));
        }
        return new Cells(screen.cols(), screen.rows(), lines, cursor);
    }

    /**
     * The rows drawn lately, by identity: a {@link Line} never changes, so a row the screen still holds (also when
     * it moved up as output scrolled) is drawn as before at no cost. Two generations, the newer one being the rows
     * of the last view: a row not shown in the last two views is forgotten. Mutable, behind its own lock; the
     * function it serves stays pure.
     */
    private static final class Memo {
        private Palette palette;
        private boolean reverse;
        private int cols;
        private java.util.IdentityHashMap<Line, Cells.Line> now = new java.util.IdentityHashMap<>();
        private java.util.IdentityHashMap<Line, Cells.Line> before = new java.util.IdentityHashMap<>();

        void begin(Palette p, boolean r, int c) {
            if (!p.equals(palette) || r != reverse || c != cols) {
                palette = p;
                reverse = r;
                cols = c;
                now.clear();
                before.clear();
                return;
            }
            var swap = before;
            before = now;
            now = swap;
            now.clear();
        }

        Cells.Line get(Line line) {
            var known = now.get(line);
            if (known == null) {
                known = before.get(line);
                if (known != null) {
                    now.put(line, known);
                }
            }
            return known;
        }

        void put(Line line, Cells.Line drawn) {
            now.put(line, drawn);
        }
    }

    private static final Memo MEMO = new Memo();

    /**
     * One row as runs: cells of one look and one width together, blank stretches on the grid's own ground left out.
     * A character with marks after it is a run of its own, so a run's text is one character per cell or one cluster.
     */
    private static Cells.Line line(Line line, int cols, Palette palette, boolean reverse, Optional<Selection> selection,
                                   long row) {
        var runs = new ArrayList<Cells.Run>();
        var text = new StringBuilder();
        Cells.Look look = null;
        long bits = 0;
        boolean wasSelected = false;
        boolean wasDrawn = false;
        int start = 0;
        int per = 1;
        int cells = 0;
        int width = Math.min(cols, line.cols());
        for (int col = 0; col < width; col++) {
            int code = line.code(col);
            if (code == Line.TAIL) {
                continue; // the second half of a wide character
            }
            int w = Math.min(line.widthAt(col), cols - col);
            long a = line.attr(col);
            boolean selected = selection.isPresent() && selection.get().holds(row, col);
            boolean cluster = code <= -2;
            boolean drawn = drawing(code);
            if (look == null || a != bits || selected != wasSelected || drawn != wasDrawn || w != per || cluster) {
                flush(runs, text, start, cells, look, false);
                text.setLength(0);
                if (look == null || a != bits || selected != wasSelected || drawn != wasDrawn) {
                    look = look(new Attrs(a), palette, reverse, selected, drawn);
                }
                bits = a;
                wasSelected = selected;
                wasDrawn = drawn;
                start = col;
                per = w;
                cells = 0;
            }
            line.appendText(code, text);
            cells += w;
            if (cluster) {
                flush(runs, text, start, cells, look, true);
                text.setLength(0);
                start = col + w;
                cells = 0;
            }
        }
        flush(runs, text, start, cells, look, false);
        return runs.isEmpty() ? Cells.Line.EMPTY : new Cells.Line(runs);
    }

    private static void flush(List<Cells.Run> runs, StringBuilder text, int start, int cells, Cells.Look look,
                              boolean cluster) {
        if (look == null || text.isEmpty() || cells == 0) {
            return;
        }
        String s = text.toString();
        int column = start;
        boolean bare = look.background().isEmpty() && !look.underline() && !look.strike();
        if (bare && !cluster) { // blanks on the grid's ground need no run
            int lead = 0;
            while (lead < s.length() && s.charAt(lead) == ' ') {
                lead++;
            }
            int end = s.length();
            while (end > lead && s.charAt(end - 1) == ' ') {
                end--;
            }
            if (lead == end) {
                return;
            }
            cells -= lead + s.length() - end; // blanks are one cell each, so a run of them is of narrow cells
            s = s.substring(lead, end);
            column += lead;
        }
        runs.add(new Cells.Run(column, s, Math.max(1, cells), look));
    }

    /**
     * Whether a cell holding {@code code} is part of a drawing rather than text: box drawing, block elements,
     * geometric shapes, the legacy computing symbols (sextants, wedges) and the Powerline separators. Programs build
     * frames, bars, logos and half-cell edges from these, often in a colour chosen to sit just off its ground, so
     * they keep the program's colours and the least contrast is not applied to them.
     */
    static boolean drawing(int code) {
        return code >= 0x2500 && code <= 0x25FF || code >= 0x1FB00 && code <= 0x1FBFF
                || code >= 0xE0B0 && code <= 0xE0D7;
    }

    /** How a cell with {@code a} is drawn: its colours resolved, inverse and hidden and faint text applied. */
    static Cells.Look look(Attrs a, Palette palette, boolean reverse, boolean selected) {
        return look(a, palette, reverse, selected, false);
    }

    /**
     * {@link #look(Attrs, Palette, boolean, boolean)}, the foreground kept as resolved, without the least contrast,
     * when the cell is part of a {@link #drawing(int)}.
     */
    static Cells.Look look(Attrs a, Palette palette, boolean reverse, boolean selected, boolean drawing) {
        var fg = palette.resolve(a.fg(), palette.foreground());
        if (a.bold() && a.fg() instanceof Color.Indexed(var i) && i < 8) {
            fg = palette.indexed(i + 8); // bold ANSI colours are bright, as xterm draws them
        }
        Optional<lotus.api.Color> bg = a.bg() instanceof Color.Default ? Optional.empty()
                : Optional.of(palette.resolve(a.bg(), palette.background()));
        if (a.inverse() != reverse) {
            var was = fg;
            fg = bg.orElse(palette.background());
            bg = Optional.of(was);
        }
        if (selected) {
            bg = Optional.of(palette.selection());
        }
        var ground = over(bg.orElse(palette.background()), palette.background());
        if (!drawing) {
            fg = readable(fg, ground, palette.contrast(), palette.measure());
        }
        if (a.faint()) {
            fg = fg.withAlpha(0.6);
        }
        if (a.invisible()) {
            fg = bg.orElse(palette.background());
        }
        return new Cells.Look(fg, bg, a.bold(), a.italic(), a.underline(), a.strike());
    }

    /**
     * {@code cells} with what an input method is composing drawn at the cursor, underlined, over what is there (as
     * far as the row reaches), and the cursor after it: Vietnamese typed with Telex shows {@code tiếng} as it forms,
     * before the input method commits it. The program is not told until the commit. Pure; no cursor or no text gives
     * the cells as they are.
     */
    public static Cells composing(Cells cells, String text, Palette palette) {
        if (text.isEmpty() || cells.cursor().isEmpty()) {
            return cells;
        }
        var c = cells.cursor().get();
        // on the row's own ground where the program painted one (an input box), else the terminal's
        var ground = c.row() < cells.lines().size() ? cells.lines().get(c.row()).runs().stream()
                .filter(r -> r.column() <= c.column() && r.end() > c.column()).findFirst()
                .flatMap(r -> r.look().background()) : Optional.<lotus.api.Color>empty();
        var look = new Cells.Look(palette.foreground(), Optional.of(ground.orElse(palette.background())), false, false,
                true, false);
        var pieces = new ArrayList<Cells.Run>();
        int col = c.column();
        for (int i = 0; i < text.length() && col < cells.columns(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            int w = Widths.of(cp);
            if (w == 0) {
                if (!pieces.isEmpty()) { // a mark joins the character before it
                    var last = pieces.removeLast();
                    pieces.add(new Cells.Run(last.column(), last.text() + Character.toString(cp), last.width(), look));
                }
                continue;
            }
            if (col + w > cells.columns()) {
                break;
            }
            pieces.add(new Cells.Run(col, Character.toString(cp), w, look));
            col += w;
        }
        if (pieces.isEmpty()) {
            return cells;
        }
        int from = c.column();
        int to = col;
        var lines = new ArrayList<>(cells.lines());
        while (lines.size() <= c.row()) {
            lines.add(Cells.Line.EMPTY);
        }
        var runs = new ArrayList<Cells.Run>();
        for (var run : lines.get(c.row()).runs()) {
            if (run.end() <= from || run.column() >= to) {
                runs.add(run);
                continue;
            }
            // a run the composed text covers in part keeps what lies before it and what lies after it
            var before = run.column() < from ? runWithin(run, from) : null;
            var after = run.end() > to ? runFrom(run, to) : null;
            if (before != null) {
                runs.add(before);
            }
            if (after != null) {
                runs.add(after);
            }
        }
        runs.addAll(pieces);
        runs.sort(java.util.Comparator.comparingInt(Cells.Run::column));
        lines.set(c.row(), new Cells.Line(runs));
        var cursor = new Cells.Cursor(c.row(), Math.min(to, cells.columns() - 1), c.shape(), c.color());
        return new Cells(cells.columns(), cells.rows(), lines, Optional.of(cursor));
    }

    /**
     * A stretch of a view's row laid on a background: cells {@code from} up to, not including, {@code to} of row
     * {@code row} of the view (0 its top).
     */
    public record Mark(int row, int from, int to, lotus.api.Color background) {
        public Mark {
            Objects.requireNonNull(background, "background");
        }
    }

    /**
     * {@code cells} with each mark's cells on its background, their text kept readable on it as {@code palette} asks;
     * blanks inside a mark take it too. A run a mark covers in part is cut at the mark's edges; a cluster it touches
     * takes the mark whole. Marks past the grid are left out. Pure; no marks give the cells as they are.
     */
    public static Cells marked(Cells cells, List<Mark> marks, Palette palette) {
        if (marks.isEmpty()) {
            return cells;
        }
        var lines = new ArrayList<>(cells.lines());
        var byRow = new java.util.TreeMap<Integer, List<Mark>>();
        for (var mark : marks) {
            if (mark.row() >= 0 && mark.row() < cells.rows() && mark.from() < cells.columns() && mark.to() > mark.from()) {
                byRow.computeIfAbsent(mark.row(), r -> new ArrayList<>()).add(mark);
            }
        }
        for (var entry : byRow.entrySet()) {
            int row = entry.getKey();
            var own = entry.getValue();
            while (lines.size() <= row) {
                lines.add(Cells.Line.EMPTY);
            }
            var covered = new boolean[cells.columns()];
            var runs = new ArrayList<Cells.Run>();
            for (var run : lines.get(row).runs()) {
                cut(run, own, palette, runs, covered);
            }
            for (var mark : own) {
                for (int col = mark.from(); col < Math.min(mark.to(), cells.columns()); col++) {
                    if (!covered[col]) {
                        covered[col] = true;
                        runs.add(new Cells.Run(col, " ", 1, onMark(new Cells.Look(palette.foreground(), Optional.empty(),
                                false, false, false, false), mark, palette)));
                    }
                }
            }
            runs.sort(java.util.Comparator.comparingInt(Cells.Run::column));
            lines.set(row, new Cells.Line(runs));
        }
        return new Cells(cells.columns(), cells.rows(), lines, cells.cursor());
    }

    /** Adds {@code run} to {@code out}, cut at the edges of {@code marks}, the parts under one on its background. */
    private static void cut(Cells.Run run, List<Mark> marks, Palette palette, List<Cells.Run> out, boolean[] covered) {
        var touching = marks.stream().filter(m -> m.from() < run.end() && m.to() > run.column()).toList();
        for (int col = run.column(); col < Math.min(run.end(), covered.length); col++) {
            covered[col] = true;
        }
        if (touching.isEmpty()) {
            out.add(run);
            return;
        }
        if (runWithin(run, run.end()) == null) { // a cluster takes the mark whole
            out.add(new Cells.Run(run.column(), run.text(), run.width(), onMark(run.look(), touching.getFirst(),
                    palette)));
            return;
        }
        var edges = new java.util.TreeSet<Integer>();
        edges.add(run.column());
        edges.add(run.end());
        for (var m : touching) {
            edges.add(Math.max(run.column(), m.from()));
            edges.add(Math.min(run.end(), m.to()));
        }
        Integer from = null;
        for (int edge : edges) {
            if (from != null) {
                var part = slice(run, from, edge);
                if (part != null) {
                    int at = from;
                    var mark = touching.stream().filter(m -> m.from() <= at && m.to() > at).findFirst();
                    out.add(mark.isEmpty() ? part : new Cells.Run(part.column(), part.text(), part.width(),
                            onMark(part.look(), mark.get(), palette)));
                }
            }
            from = edge;
        }
    }

    /** The cells of a one-character-per-cell {@code run} from column {@code from} up to {@code to}, or null if none. */
    private static Cells.Run slice(Cells.Run run, int from, int to) {
        var head = to >= run.end() ? run : runWithin(run, to);
        return head == null ? null : from <= head.column() ? head : runFrom(head, from);
    }

    /** {@code look} on {@code mark}'s background, its text moved to read on it. */
    private static Cells.Look onMark(Cells.Look look, Mark mark, Palette palette) {
        var ground = over(over(mark.background(), look.background().orElse(palette.background())),
                palette.background());
        var fg = readable(look.foreground(), ground, palette.contrast(), palette.measure());
        return new Cells.Look(fg, Optional.of(ground), look.bold(), look.italic(), look.underline(), look.strike());
    }

    /** The part of a one-character-per-cell {@code run} before column {@code end}, or null if none. */
    private static Cells.Run runWithin(Cells.Run run, int end) {
        int count = run.text().codePointCount(0, run.text().length());
        int per = Math.max(1, run.width() / Math.max(1, count));
        if (count * per != run.width()) {
            return null; // a cluster: drop it rather than cut it
        }
        int keep = (end - run.column()) / per;
        if (keep <= 0) {
            return null;
        }
        var text = run.text().substring(0, run.text().offsetByCodePoints(0, keep));
        return new Cells.Run(run.column(), text, keep * per, run.look());
    }

    /** The part of a one-character-per-cell {@code run} from column {@code start} on, or null if none. */
    private static Cells.Run runFrom(Cells.Run run, int start) {
        int count = run.text().codePointCount(0, run.text().length());
        int per = Math.max(1, run.width() / Math.max(1, count));
        if (count * per != run.width()) {
            return null; // a cluster: drop it rather than cut it
        }
        int skip = (start - run.column() + per - 1) / per;
        if (skip >= count) {
            return null;
        }
        var text = run.text().substring(run.text().offsetByCodePoints(0, skip));
        return new Cells.Run(run.column() + skip * per, text, (count - skip) * per, run.look());
    }

    /** {@code c} drawn over the opaque {@code ground}, as one opaque colour. */
    static lotus.api.Color over(lotus.api.Color c, lotus.api.Color ground) {
        double a = c.alpha() / 255.0;
        return lotus.api.Color.rgb((int) Math.round(c.red() * a + ground.red() * (1 - a)),
                (int) Math.round(c.green() * a + ground.green() * (1 - a)),
                (int) Math.round(c.blue() * a + ground.blue() * (1 - a)));
    }

    /** WCAG relative luminance of an opaque colour. */
    static double luminance(lotus.api.Color c) {
        return 0.2126 * linear(c.red()) + 0.7152 * linear(c.green()) + 0.0722 * linear(c.blue());
    }

    private static double linear(int channel) {
        double v = channel / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** WCAG contrast ratio of two opaque colours, 1 to 21. */
    static double contrast(lotus.api.Color a, lotus.api.Color b) {
        double x = luminance(a);
        double y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /** How the contrast of text with its ground is measured. */
    public enum Measure {
        /** The WCAG 2 ratio, 1 to 21. */
        WCAG,
        /** APCA's lightness contrast as a magnitude, 0 to about 106, dark text on light and light on dark alike. */
        APCA
    }

    /**
     * APCA's lightness contrast Lc of opaque {@code text} on opaque {@code ground} (version 0.0.98G): positive for
     * dark text on a light ground, negative for light on dark, 0 when they are too close to tell.
     */
    static double apca(lotus.api.Color text, lotus.api.Color ground) {
        double t = clampBlack(screenY(text));
        double g = clampBlack(screenY(ground));
        if (Math.abs(g - t) < 0.0005) {
            return 0;
        }
        if (g > t) {
            double sapc = (Math.pow(g, 0.56) - Math.pow(t, 0.57)) * 1.14;
            return sapc < 0.1 ? 0 : (sapc - 0.027) * 100;
        }
        double sapc = (Math.pow(g, 0.65) - Math.pow(t, 0.62)) * 1.14;
        return sapc > -0.1 ? 0 : (sapc + 0.027) * 100;
    }

    private static double screenY(lotus.api.Color c) {
        return 0.2126729 * Math.pow(c.red() / 255.0, 2.4) + 0.7151522 * Math.pow(c.green() / 255.0, 2.4)
                + 0.0721750 * Math.pow(c.blue() / 255.0, 2.4);
    }

    private static double clampBlack(double y) {
        return y < 0.022 ? y + Math.pow(0.022 - y, 1.414) : y;
    }

    /** The contrast of opaque {@code text} on opaque {@code ground} as {@code by} measures it. */
    static double contrast(lotus.api.Color text, lotus.api.Color ground, Measure by) {
        return by == Measure.WCAG ? contrast(text, ground) : Math.abs(apca(text, ground));
    }

    /** {@link #readable(lotus.api.Color, lotus.api.Color, double, Measure)} by the WCAG ratio. */
    static lotus.api.Color readable(lotus.api.Color fg, lotus.api.Color ground, double ratio) {
        return readable(fg, ground, ratio, Measure.WCAG);
    }

    /**
     * {@code fg} moved toward black or white, whichever the ground leaves more room for, just far enough to keep
     * {@code least} with {@code ground} as {@code by} measures it (as far as it can). A colour that already reads is
     * returned as it is.
     */
    static lotus.api.Color readable(lotus.api.Color fg, lotus.api.Color ground, double least, Measure by) {
        if (least <= (by == Measure.WCAG ? 1 : 0) || contrast(over(fg, ground), ground, by) >= least) {
            return fg;
        }
        var solid = over(fg, ground);
        var toward = luminance(ground) > 0.18 ? lotus.api.Color.BLACK : lotus.api.Color.WHITE;
        double lo = 0;
        double hi = 1;
        for (int i = 0; i < 12; i++) {
            double mid = (lo + hi) / 2;
            if (contrast(mix(solid, toward, mid), ground, by) >= least) {
                hi = mid;
            } else {
                lo = mid;
            }
        }
        return mix(solid, toward, hi);
    }

    private static lotus.api.Color mix(lotus.api.Color a, lotus.api.Color b, double t) {
        return lotus.api.Color.rgb((int) Math.round(a.red() + (b.red() - a.red()) * t),
                (int) Math.round(a.green() + (b.green() - a.green()) * t),
                (int) Math.round(a.blue() + (b.blue() - a.blue()) * t));
    }

    /**
     * The text of {@code selection}: rows joined by line breaks, except where a row went on because it did not
     * fit, each row's trailing blanks dropped. Pure.
     */
    public static String text(Screen screen, Selection selection) {
        var start = selection.start();
        var end = selection.end();
        long last = last(screen);
        var out = new StringBuilder();
        for (long row = Math.max(first(screen), start.row()); row <= Math.min(end.row(), last); row++) {
            var line = lineAt(screen, row);
            int from = row == start.row() ? start.column() : 0;
            int to = row == end.row() ? end.column() : line.cols();
            var part = new StringBuilder();
            for (int col = Math.max(0, from); col < Math.min(to, line.cols()); col++) {
                var cell = line.cell(col);
                if (cell.width() != 0) {
                    part.append(cell.text());
                }
            }
            boolean goesOn = line.wrapped() && row < end.row();
            out.append(goesOn ? part : part.toString().stripTrailing());
            if (row < end.row() && !goesOn) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    /**
     * The word at {@code at}, for a double click: the run of letters, digits and {@code -_./~:@} around it, or the
     * cell alone. Pure.
     */
    public static Selection word(Screen screen, Spot at) {
        if (at.row() < first(screen) || at.row() > last(screen)) {
            return new Selection(at, at);
        }
        var line = lineAt(screen, at.row());
        int col = Math.max(0, Math.min(at.column(), line.cols() - 1));
        if (!wordy(line.cell(col).text())) {
            return new Selection(new Spot(at.row(), col), new Spot(at.row(), col + 1));
        }
        int from = col;
        while (from > 0 && (line.cell(from - 1).width() == 0 || wordy(line.cell(from - 1).text()))) {
            from--;
        }
        int to = col + 1;
        while (to < line.cols() && (line.cell(to).width() == 0 || wordy(line.cell(to).text()))) {
            to++;
        }
        return new Selection(new Spot(at.row(), from), new Spot(at.row(), to));
    }

    private static final java.util.regex.Pattern URL = java.util.regex.Pattern.compile(
            "(?:https?|file)://[^\\s\"'<>`]+");
    private static final java.util.regex.Pattern PATH = java.util.regex.Pattern.compile(
            "(?:[~.]{0,2}/)?(?:[\\w@+.\\-]+/)*[\\w@+\\-]*\\.\\w+(?::\\d+){1,2}"
                    + "|(?:[~.]{0,2}/)?(?:[\\w@+.\\-]+/)+[\\w@+.\\-]+\\.\\w+");

    /**
     * What a ⌘-click on {@code at} opens: the cell's hyperlink (OSC 8), else the address ({@code https://…}) or the
     * file reference ({@code src/Main.java:12:5}, a path with a slash and an extension) under it in its line (rows
     * that wrapped read as one). Trailing punctuation is left out. Pure.
     */
    public static Optional<String> linkAt(Screen screen, Spot at) {
        if (at.row() < first(screen) || at.row() > last(screen)) {
            return Optional.empty();
        }
        var row = lineAt(screen, at.row());
        var own = row.link(at.column());
        if (own.isPresent()) {
            return own;
        }
        long top = at.row();
        while (top > first(screen) && lineAt(screen, top - 1).wrapped()) {
            top--;
        }
        var text = new StringBuilder();
        int offset = -1;
        for (long r = top; r <= last(screen); r++) {
            var line = lineAt(screen, r);
            for (int c = 0; c < line.cols(); c++) {
                if (r == at.row() && c == at.column()) {
                    offset = text.length();
                }
                int code = line.code(c);
                if (code != Line.TAIL) {
                    line.appendText(code, text);
                }
            }
            if (!line.wrapped()) {
                break;
            }
        }
        if (offset < 0) {
            return Optional.empty();
        }
        for (var pattern : List.of(URL, PATH)) {
            var m = pattern.matcher(text);
            while (m.find()) {
                int end = trimmed(text, m.start(), m.end());
                if (offset >= m.start() && offset < end) {
                    return Optional.of(text.substring(m.start(), end));
                }
            }
        }
        return Optional.empty();
    }

    /** The end of {@code [start, end)} without the punctuation a sentence puts after an address. */
    private static int trimmed(CharSequence text, int start, int end) {
        while (end > start && ".,;:!?)]}'\"".indexOf(text.charAt(end - 1)) >= 0) {
            char c = text.charAt(end - 1);
            if (c == ')' && count(text, start, end, '(') >= count(text, start, end, ')')) {
                break;
            }
            end--;
        }
        return end;
    }

    private static int count(CharSequence text, int start, int end, char c) {
        int n = 0;
        for (int i = start; i < end; i++) {
            n += text.charAt(i) == c ? 1 : 0;
        }
        return n;
    }

    /** The whole row at {@code at}, for a triple click. */
    public static Selection row(Screen screen, Spot at) {
        return new Selection(new Spot(at.row(), 0), new Spot(at.row(), screen.cols()));
    }

    private static boolean wordy(String s) {
        if (s.isEmpty() || s.isBlank()) {
            return false;
        }
        int cp = s.codePointAt(0);
        return Character.isLetterOrDigit(cp) || "-_./~:@".indexOf(cp) >= 0;
    }
}
