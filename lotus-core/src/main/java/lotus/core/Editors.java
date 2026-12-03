package lotus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Node;
import lotus.api.Position;

/**
 * An editor's geometry, pure: lines, gutter, where the caret and selection are drawn, which index a point
 * falls on, and how far to scroll to show the caret. One line of text is one line on screen, tabs every
 * {@link Lines#TAB} columns; columns are measured on the line with tabs expanded.
 */
final class Editors {

    private Editors() {
    }

    /**
     * Sizes that follow from the editor's font.
     *
     * @param spec       the text's font, one line
     * @param lineHeight one line's height
     * @param advance    the width of one character of a monospaced font (used for the gutter and scrolling)
     * @param textLeft   where text starts, from the editor's left edge: after the gutter and a margin
     * @param gutter     the gutter's width (0 without line numbers)
     */
    record Metrics(TextSpec spec, float lineHeight, float advance, float textLeft, float gutter) {
    }

    static Metrics metrics(Node.Editor<?> ed, int lineCount, TextMeasurer text) {
        var spec = TextSpec.of(ed.style()).singleLine();
        float lineHeight = Math.max(1, text.measure("X", spec, Float.POSITIVE_INFINITY).height());
        float advance = Math.max(1, text.measure("0000000000", spec, Float.POSITIVE_INFINITY).width() / 10);
        float gutter = 0;
        if (ed.lineNumbers()) {
            int digits = Math.max(3, String.valueOf(lineCount).length());
            gutter = (digits + 2) * advance;
        }
        return new Metrics(spec, lineHeight, advance, gutter + advance, gutter);
    }

    /** How far the text can scroll up: until its last line sits at the bottom. */
    static float maxY(Lines lines, Metrics m, Rect box) {
        return Math.max(0, lines.count() * m.lineHeight() - box.height());
    }

    /** How far the text can scroll left: until its longest line's end shows, with a little room. */
    static float maxX(Lines lines, Metrics m, Rect box) {
        int longest = 0;
        for (int i = 0; i < lines.count(); i++) {
            longest = Math.max(longest, Lines.expand(lines.line(i)).length());
        }
        return Math.max(0, (longest + 2) * m.advance() + m.textLeft() - box.width());
    }

    /** The x of index {@code i} within its line's text area, unscrolled (0 at the line's start). */
    static float x(Lines lines, int i, Metrics m, TextMeasurer text) {
        int line = lines.lineOf(i);
        var raw = lines.line(line);
        var shown = Lines.expand(raw);
        return text.caretX(shown, m.spec(), Lines.expandedIndex(raw, i - lines.start(line)));
    }

    /** The index under {@code p}: the nearest caret position on the line under it. */
    static int indexAt(Lines lines, Interaction.Area area, Metrics m, Rect box, Point p, TextMeasurer text) {
        int line = Math.clamp((int) Math.floor((p.y() - box.y() + area.scrollY()) / m.lineHeight()), 0,
                lines.count() - 1);
        var raw = lines.line(line);
        var shown = Lines.expand(raw);
        int expanded = text.indexAt(shown, m.spec(), p.x() - box.x() - m.textLeft() + area.scrollX());
        return lines.start(line) + Lines.rawIndex(raw, expanded);
    }

    /**
     * The index of the character under {@code p}, if there is one: not in the gutter, not above the first line or
     * below the last, not past the end of a line's last character. Unlike {@link #indexAt}, which gives the nearest
     * caret position, the character is the one whose cell holds the point. It is always inside the text.
     */
    static java.util.OptionalInt charAt(Lines lines, Interaction.Area area, Metrics m, Rect box, Point p,
                                        TextMeasurer text) {
        float y = p.y() - box.y() + area.scrollY();
        float x = p.x() - box.x() - m.textLeft() + area.scrollX();
        int line = (int) Math.floor(y / m.lineHeight());
        if (y < 0 || x < 0 || line >= lines.count()) {
            return java.util.OptionalInt.empty();
        }
        var raw = lines.line(line);
        var shown = Lines.expand(raw);
        int nearest = Lines.rawIndex(raw, text.indexAt(shown, m.spec(), x));
        float edge = text.caretX(shown, m.spec(), Lines.expandedIndex(raw, nearest));
        if (x >= edge) {
            return nearest < raw.length() ? java.util.OptionalInt.of(lines.start(line) + nearest)
                    : java.util.OptionalInt.empty();
        }
        int before = 0;
        for (int b : Graphemes.boundaries(raw)) {
            if (b >= nearest) {
                break;
            }
            before = b;
        }
        return java.util.OptionalInt.of(lines.start(line) + before);
    }

    /** {@code area} scrolled just enough to show its caret, and kept in range. */
    static Interaction.Area reveal(Interaction.Area area, Metrics m, Rect box, TextMeasurer text) {
        var lines = Lines.of(area.edit().shown());
        int caret = area.edit().shownCaret();
        int line = lines.lineOf(caret);
        float top = line * m.lineHeight();
        float y = area.scrollY();
        if (top < y) {
            y = top;
        } else if (top + m.lineHeight() > y + box.height()) {
            y = top + m.lineHeight() - box.height();
        }
        float cx = x(lines, caret, m, text);
        float width = box.width() - m.textLeft() - m.advance();
        float x = area.scrollX();
        if (cx < x) {
            x = Math.max(0, cx - 4 * m.advance());
        } else if (cx > x + width) {
            x = cx - width + 4 * m.advance();
        }
        return area.scrolled(Math.clamp(x, 0, Math.max(x, maxX(lines, m, box))), Math.clamp(y, 0, maxY(lines, m, box)));
    }

    /**
     * {@code area} scrolled to show its caret, centring its line when it was off screen: what a find or
     * "go to line" should do, so the match has context above and below.
     */
    static Interaction.Area centre(Interaction.Area area, Metrics m, Rect box, TextMeasurer text) {
        var lines = Lines.of(area.edit().shown());
        float top = lines.lineOf(area.edit().shownCaret()) * m.lineHeight();
        boolean visible = top >= area.scrollY() && top + m.lineHeight() <= area.scrollY() + box.height();
        var moved = visible ? area : area.scrolled(area.scrollX(), top - (box.height() - m.lineHeight()) / 2);
        return reveal(clamp(moved, m, box), m, box, text);
    }

    /** {@code area} with its scroll kept in range for its text and box. */
    static Interaction.Area clamp(Interaction.Area area, Metrics m, Rect box) {
        var lines = Lines.of(area.edit().shown());
        return area.scrolled(Math.clamp(area.scrollX(), 0, maxX(lines, m, box)),
                Math.clamp(area.scrollY(), 0, maxY(lines, m, box)));
    }

    /** Where the caret is, as people count: line and column from 1. */
    static Position position(TextEdit edit) {
        var lines = Lines.of(edit.text());
        return new Position(lines.lineOf(edit.caret()) + 1, lines.column(edit.caret()) + 1, edit.caret(),
                edit.selectionEnd() - edit.selectionStart(), edit.anchor());
    }

    /** How many lines one page moves: the lines that fit, less one kept for context. */
    static int page(Metrics m, Rect box) {
        return Math.max(1, (int) (box.height() / m.lineHeight()) - 1);
    }

    // ---- what to draw ---------------------------------------------------------------------------

    /** The editor as drawn: visible rows, caret, selection, marks, matched brackets and composition, in window coordinates. */
    static Interaction.EditorView view(NodeId id, LayoutBox<?> box, Node.Editor<?> ed, Interaction.Area area,
                                       boolean focused, boolean caretOn, TextMeasurer text) {
        var edit = area.edit();
        var lines = Lines.of(edit.shown());
        var m = metrics(ed, lines.count(), text);
        var b = box.bounds();
        float left = b.x() + m.textLeft() - area.scrollX();
        int first = Math.max(0, (int) Math.floor(area.scrollY() / m.lineHeight()));
        int last = Math.min(lines.count() - 1, (int) Math.floor((area.scrollY() + b.height()) / m.lineHeight()));
        var rows = new ArrayList<Interaction.Row>();
        var colours = Highlights.rows(id, ed.highlighter(), lines, first, last);
        for (int i = first; i <= last; i++) {
            var raw = lines.line(i);
            var runs = new ArrayList<lotus.api.Highlighter.Token>();
            if (!colours.isEmpty()) {
                for (var t : colours.get(i - first).tokens()) { // into indices of the tab-expanded line
                    int s0 = Math.min(t.start(), raw.length());
                    int e0 = Math.min(t.end(), raw.length());
                    if (e0 > s0) {
                        runs.add(new lotus.api.Highlighter.Token(Lines.expandedIndex(raw, s0),
                                Lines.expandedIndex(raw, e0), t.style()));
                    }
                }
            }
            rows.add(new Interaction.Row(i + 1, Lines.expand(raw), b.y() + i * m.lineHeight() - area.scrollY(), runs));
        }
        var selection = new ArrayList<Rect>();
        if (edit.hasSelection() && !edit.composing()) {
            spans(lines, edit.selectionStart(), edit.selectionEnd(), first, last, m, b, area, text, selection, true);
        }
        var carets = new ArrayList<Rect>();
        for (var r : area.extra()) { // the other selections (task 1.6)
            if (r.end() > edit.shown().length()) {
                continue;
            }
            if (!r.empty()) {
                spans(lines, r.start(), r.end(), first, last, m, b, area, text, selection, true);
            } else if (focused && caretOn) {
                int line = lines.lineOf(r.head());
                if (line >= first && line <= last) {
                    carets.add(new Rect(left + x(lines, r.head(), m, text),
                            b.y() + line * m.lineHeight() - area.scrollY(), Interaction.CARET_WIDTH, m.lineHeight()));
                }
            }
        }
        var marks = new ArrayList<Rect>();
        for (var r : ed.marks()) {
            if (r.end() <= edit.shown().length()) {
                spans(lines, r.start(), r.end(), first, last, m, b, area, text, marks, false);
            }
        }
        var brackets = new ArrayList<Rect>();
        if (focused && !edit.hasSelection() && !edit.composing() && !ed.syntax().brackets().isEmpty()) {
            Brackets.at(edit.text(), edit.caret(), ed.syntax()).ifPresent(match -> {
                spans(lines, match.bracket(), match.bracket() + 1, first, last, m, b, area, text, brackets, false);
                spans(lines, match.partner(), match.partner() + 1, first, last, m, b, area, text, brackets, false);
            });
        }
        Optional<Rect> caret = Optional.empty();
        if (focused && caretOn && !edit.hasSelection()) {
            int at = edit.shownCaret();
            int line = lines.lineOf(at);
            caret = Optional.of(new Rect(left + x(lines, at, m, text), b.y() + line * m.lineHeight() - area.scrollY(),
                    Interaction.CARET_WIDTH, m.lineHeight()));
        }
        Optional<Rect> composition = edit.composition().map(c -> {
            int start = c.start();
            int end = c.start() + c.text().length();
            int line = lines.lineOf(start);
            float x0 = x(lines, start, m, text);
            float x1 = x(lines, end, m, text);
            return new Rect(left + x0, b.y() + (line + 1) * m.lineHeight() - area.scrollY() - 1, Math.max(0, x1 - x0), 1);
        });
        var guides = new ArrayList<Rect>();
        if (ed.indent().guides().isPresent()) {
            int step = ed.indent().columns();
            for (int i = first; i <= last; i++) {
                float y = b.y() + i * m.lineHeight() - area.scrollY();
                for (int c = 0; c < guideDepth(lines, i); c += step) {
                    guides.add(new Rect(left + text.caretX(" ".repeat(c), m.spec(), c), y, 1, m.lineHeight()));
                }
            }
        }
        var waves = new ArrayList<Interaction.Wave>();
        for (var q : ed.assist().squiggles()) {
            int end = Math.min(q.range().end(), edit.shown().length());
            int start = Math.min(q.range().start(), end);
            if (end == start && end < edit.shown().length()) {
                end++; // an empty range still underlines the character after it
            }
            var spans = new ArrayList<Rect>();
            spans(lines, start, end, first, last, m, b, area, text, spans, false);
            for (var r : spans) {
                waves.add(new Interaction.Wave(r, q.color()));
            }
        }
        var links = new ArrayList<Rect>();
        ed.assist().links().shown().filter(r -> r.end() <= edit.shown().length() && r.end() > r.start())
                .ifPresent(r -> spans(lines, r.start(), r.end(), first, last, m, b, area, text, links, false));
        return new Interaction.EditorView(box, m.spec(), m.lineHeight(), m.gutter(), left, rows, selection, marks,
                brackets, caret, carets, composition, guides, waves, links, minimap(id, ed, lines, area, m, b),
                bars(ed, lines, first, last, m, b, area), ghost(ed, edit, lines, first, last, m, b, left, area, text));
    }

    /**
     * Where the editor's {@link lotus.api.Ghost} is drawn: at its index, or after its line's text when text that is
     * not blank follows the index there; nothing while an input method composes, past the text, or off screen.
     */
    private static Optional<Interaction.GhostText> ghost(Node.Editor<?> ed, TextEdit edit, Lines lines, int first,
                                                         int last, Metrics m, Rect b, float left, Interaction.Area area,
                                                         TextMeasurer text) {
        var g = ed.assist().ghost();
        if (g.isEmpty() || g.get().text().isEmpty() || edit.composing() || g.get().at() > edit.shown().length()) {
            return Optional.empty();
        }
        int at = g.get().at();
        int line = lines.lineOf(at);
        if (line < first || line > last) {
            return Optional.empty();
        }
        int end = lines.end(line);
        int from = edit.shown().subSequence(at, end).toString().isBlank() ? at : end;
        return Optional.of(new Interaction.GhostText(left + x(lines, from, m, text),
                b.y() + line * m.lineHeight() - area.scrollY(), g.get().text(), g.get().color()));
    }

    // ---- diff bars --------------------------------------------------------------------------------

    /** How wide a diff bar is, and how tall the zone of a removal's triangle. */
    static final float BAR_WIDTH = 3, POINT_HEIGHT = 7;

    /** Whether {@code mark} lies beyond the text: a removal may sit just below the last line, a bar may not. */
    private static boolean past(lotus.api.GutterMark mark, Lines lines) {
        return mark.point() ? mark.from() > lines.count() : mark.from() >= lines.count();
    }

    /**
     * The gutter's diff bars for lines {@code first} to {@code last}: each {@link lotus.api.GutterMark} as a bar at the
     * gutter's right edge, from its first line's top to its last line's bottom. It sits in the space between the
     * numbers and the text, so the text does not move when marks come and go. A mark past the text is dropped.
     */
    private static List<Interaction.Bar> bars(Node.Editor<?> ed, Lines lines, int first, int last, Metrics m, Rect b,
                                              Interaction.Area area) {
        var out = new ArrayList<Interaction.Bar>();
        if (m.gutter() <= 0) {
            return out;
        }
        float x = b.x() + m.gutter() - BAR_WIDTH;
        for (var mark : ed.assist().gutterMarks()) {
            if (past(mark, lines) || mark.to() < first || mark.from() > last + 1) {
                continue;
            }
            float top = b.y() + mark.from() * m.lineHeight() - area.scrollY();
            if (mark.point()) {
                out.add(new Interaction.Bar(new Rect(x - 2, top - POINT_HEIGHT / 2, BAR_WIDTH + 2, POINT_HEIGHT),
                        mark.color(), true));
            } else {
                int to = Math.min(mark.to(), lines.count());
                out.add(new Interaction.Bar(new Rect(x, top, BAR_WIDTH, (to - mark.from()) * m.lineHeight()),
                        mark.color(), false));
            }
        }
        return out;
    }

    // ---- the minimap ------------------------------------------------------------------------------

    /** How wide the minimap is, how tall one of its lines, and how wide one character. */
    static final float MINI_WIDTH = 96, MINI_LINE = 2, MINI_CHAR = 1.25f;

    /** The minimap's strip, inside the editor's box, when the editor has one. */
    static Optional<Rect> miniArea(Node.Editor<?> ed, Rect b) {
        if (!ed.assist().minimap() || b.width() < MINI_WIDTH * 4) {
            return Optional.empty();
        }
        return Optional.of(new Rect(b.x() + b.width() - MINI_WIDTH, b.y(), MINI_WIDTH, b.height()));
    }

    /** The minimap's scale for a file of {@code lines} in an editor of box {@code b}. */
    static MiniScale miniScale(Lines lines, Metrics m, Rect b) {
        return new MiniScale(lines.count(), b.height(), m.lineHeight());
    }

    private static Optional<Interaction.Minimap> minimap(NodeId id, Node.Editor<?> ed, Lines lines, Interaction.Area area,
                                                        Metrics m, Rect b) {
        var strip = miniArea(ed, b);
        if (strip.isEmpty()) {
            return Optional.empty();
        }
        var a = strip.get();
        var scale = miniScale(lines, m, b);
        float scroll = scale.shift(area.scrollY());
        int first = (int) Math.floor(scroll / MINI_LINE);
        int last = Math.min(lines.count() - 1, first + (int) Math.ceil(a.height() / MINI_LINE));
        var colours = Highlights.rows(id, ed.highlighter(), lines, first, last);
        var blocks = new ArrayList<Interaction.Block>();
        int maxCols = (int) ((a.width() - 8) / MINI_CHAR);
        for (int i = first; i <= last; i++) {
            var raw = Lines.expand(lines.line(i));
            float y = a.y() + i * MINI_LINE - scroll;
            var tokens = colours.isEmpty() ? List.<lotus.api.Highlighter.Token>of() : colours.get(i - first).tokens();
            int col = 0;
            while (col < raw.length() && col < maxCols) { // one block per run of non-blank characters
                while (col < raw.length() && Character.isWhitespace(raw.charAt(col))) {
                    col++;
                }
                int start = col;
                while (col < raw.length() && !Character.isWhitespace(raw.charAt(col))) {
                    col++;
                }
                if (col > start) {
                    int at = start;
                    var colour = tokens.stream().filter(t -> t.start() <= at && at < t.end())
                            .flatMap(t -> t.style().color().stream()).findFirst();
                    blocks.add(new Interaction.Block(new Rect(a.x() + 4 + start * MINI_CHAR, y,
                            (Math.min(col, maxCols) - start) * MINI_CHAR, MINI_LINE * 0.75f), colour));
                }
            }
        }
        var ticks = new ArrayList<Interaction.Bar>();
        for (var mark : ed.assist().gutterMarks()) {
            if (past(mark, lines)) {
                continue;
            }
            float y = a.y() + mark.from() * MINI_LINE - scroll;
            int to = Math.min(mark.to(), lines.count());
            ticks.add(new Interaction.Bar(new Rect(a.x() + 1, y, 2, mark.point() ? 1.5f : (to - mark.from()) * MINI_LINE),
                    mark.color(), mark.point()));
        }
        return Optional.of(new Interaction.Minimap(a, blocks,
                new Rect(a.x(), a.y() + scale.bandTop(area.scrollY()), a.width(), scale.bandHeight()), ticks));
    }

    /** Where the caret of {@code area} is drawn in {@code box}, whether or not it blinks on now. */
    static Rect caretRect(LayoutBox<?> box, Node.Editor<?> ed, Interaction.Area area, TextMeasurer text) {
        var edit = area.edit();
        var lines = Lines.of(edit.shown());
        var m = metrics(ed, lines.count(), text);
        var b = box.bounds();
        int at = edit.shownCaret();
        int line = lines.lineOf(at);
        return new Rect(b.x() + m.textLeft() - area.scrollX() + x(lines, at, m, text),
                b.y() + line * m.lineHeight() - area.scrollY(), Interaction.CARET_WIDTH, m.lineHeight());
    }

    /** How far to look for a non-blank line around a blank one, for its guides. */
    private static final int GUIDE_REACH = 200;

    /**
     * The display columns of line {@code i}'s indent; a blank line takes the lesser indent of the nearest
     * non-blank lines around it, so guides run on through the gaps inside a block.
     */
    static int guideDepth(Lines lines, int i) {
        int own = indentColumns(lines.line(i));
        if (own >= 0) {
            return own;
        }
        int up = 0;
        for (int j = i - 1; j >= Math.max(0, i - GUIDE_REACH); j--) {
            int d = indentColumns(lines.line(j));
            if (d >= 0) {
                up = d;
                break;
            }
        }
        int down = 0;
        for (int j = i + 1; j < Math.min(lines.count(), i + GUIDE_REACH); j++) {
            int d = indentColumns(lines.line(j));
            if (d >= 0) {
                down = d;
                break;
            }
        }
        return Math.min(up, down);
    }

    /** The display columns of {@code line}'s leading spaces and tabs, or -1 when it is blank. */
    private static int indentColumns(String line) {
        var expanded = Lines.expand(line);
        int n = 0;
        while (n < expanded.length() && expanded.charAt(n) == ' ') {
            n++;
        }
        return n == expanded.length() ? -1 : n;
    }

    /** Rectangles covering {@code [from, to)} on the visible lines; selections reach past line ends. */
    private static void spans(Lines lines, int from, int to, int first, int last, Metrics m, Rect b,
                              Interaction.Area area, TextMeasurer text, List<Rect> out, boolean pastEnd) {
        int a = Math.max(lines.lineOf(from), first);
        int z = Math.min(lines.lineOf(to), last);
        float left = b.x() + m.textLeft() - area.scrollX();
        for (int line = a; line <= z; line++) {
            int s = Math.max(from, lines.start(line));
            int e = Math.min(to, lines.end(line));
            float x0 = x(lines, s, m, text);
            float x1 = x(lines, e, m, text);
            if (pastEnd && to > lines.end(line)) {
                x1 += m.advance() / 2; // a selected line break shows as a sliver past the line's end
            }
            if (x1 > x0) {
                out.add(new Rect(left + x0, b.y() + line * m.lineHeight() - area.scrollY(), x1 - x0, m.lineHeight()));
            }
        }
    }
}
