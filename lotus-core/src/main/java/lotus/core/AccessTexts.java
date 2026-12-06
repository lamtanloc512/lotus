package lotus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Cells;
import lotus.api.Node;
import lotus.core.vt.Widths;

/**
 * The text boxes show a screen reader, read from the runtime's editing state: a field's value with its caret while
 * it has the focus, the rows an editor shows with its selection, a terminal's screen with its cursor. Where each
 * character stands is where the painter draws it.
 *
 * <p>Value type: compared by the identity of the editors' states it reads, so a tree built from an equal one is the
 * same tree. Pure.
 *
 * @param areas the editors' states, by box
 * @param focus the focus, with a focused field's editing state
 * @param text  the measurer the boxes are drawn with
 */
record AccessTexts(Map<NodeId, Interaction.Area> areas, Optional<Interaction.Focus> focus, TextMeasurer text)
        implements AccessTree.Texts {

    AccessTexts {
        Objects.requireNonNull(areas, "areas");
        Objects.requireNonNull(focus, "focus");
        Objects.requireNonNull(text, "text");
    }

    @Override
    public Optional<AccessText> of(LayoutBox<?> box, NodeId path) {
        return switch (box.content()) {
            case Node.Input<?> in -> Optional.of(input(box, in, path));
            case Node.Editor<?> ed -> editor(box, ed, path);
            case Node.Grid<?> g -> Optional.of(grid(box, g));
            default -> Optional.empty();
        };
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof AccessTexts t && areas == t.areas && text == t.text && focus.equals(t.focus);
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(areas) * 31 + focus.hashCode();
    }

    private AccessText input(LayoutBox<?> box, Node.Input<?> in, NodeId path) {
        var edit = focus.filter(f -> f.id().equals(path)).flatMap(Interaction.Focus::edit);
        var b = box.bounds();
        var spec = TextSpec.of(in.style()).singleLine();
        String shown;
        int anchor;
        int caret;
        float scroll;
        if (edit.isPresent()) {
            var e = edit.get();
            shown = e.shown().toString();
            anchor = e.composing() ? e.shownCaret() : e.anchor();
            caret = e.composing() ? e.shownCaret() : e.caret();
            scroll = Interaction.scroll(cast(box), cast(in), e, text);
        } else {
            shown = in.value();
            anchor = -1;
            caret = -1;
            scroll = 0;
        }
        var cut = cut(shown);
        var out = new ArrayList<AccessText.Run>();
        runs(cut, 0, false, k -> text.caretX(shown, spec, k), b.x() - scroll, b.y(), b.height(), out);
        return new AccessText(out, Math.min(anchor, cut.length()), Math.min(caret, cut.length()));
    }

    private Optional<AccessText> editor(LayoutBox<?> box, Node.Editor<?> ed, NodeId path) {
        var area = areas.get(path);
        if (area == null) {
            return Optional.empty();
        }
        var edit = area.edit();
        var shown = edit.shown();
        var lines = Lines.of(shown);
        var m = Editors.metrics(ed, lines.count(), text);
        var b = box.bounds();
        var map = Editors.map(area, m, b);
        float left = b.x() + m.textLeft() - area.scrollX();
        int first = map.atOrAbove((int) Math.floor(area.scrollY() / m.lineHeight()));
        int last = map.atOrAbove((int) Math.floor((area.scrollY() + b.height()) / m.lineHeight()));
        var out = new ArrayList<AccessText.Run>();
        int budget = AccessTree.TEXT_LIMIT;
        for (int i = first; i <= last && budget > 0; i++) {
            var r = map.row(i);
            boolean breaks = r.end() == lines.end(r.line()) && r.end() < shown.length();
            int end = r.end() + (breaks ? 1 : 0);
            if (end - r.start() > budget) {
                break;
            }
            var row = shown.slice(r.start(), end).toString();
            var seg = Editors.segment(map, r);
            int start = r.start();
            float y = b.y() + Editors.top(map, i, m) - area.scrollY();
            runs(row, start, breaks,
                    k -> Editors.caretX(seg, seg.at(Math.min(start + k, r.end())), m, text), left, y, m.lineHeight(),
                    out);
            budget -= row.length();
        }
        int anchor = edit.composing() ? edit.shownCaret() : edit.anchor();
        int caret = edit.composing() ? edit.shownCaret() : edit.caret();
        return Optional.of(new AccessText(out, anchor, caret));
    }

    private AccessText grid(LayoutBox<?> box, Node.Grid<?> g) {
        var cells = g.cells();
        var m = Grids.metrics(g, text);
        var inner = Grids.content(g, box.bounds());
        int rows = cells.lines().size();
        var cursor = cells.cursor();
        if (cursor.isPresent()) {
            rows = Math.max(rows, cursor.get().row() + 1);
        }
        var out = new ArrayList<AccessText.Run>();
        int base = 0;
        int caret = -1;
        for (int row = 0; row < rows && base < AccessTree.TEXT_LIMIT; row++) {
            var line = row < cells.lines().size() ? cells.lines().get(row) : Cells.Line.EMPTY;
            var chars = new StringBuilder();
            var columns = new ArrayList<Integer>();
            int at = 0;
            for (var run : line.runs()) {
                for (; at < run.column(); at++) {
                    columns.add(at);
                    chars.append(' ');
                }
                var t = run.text();
                int col = run.column();
                for (int i = 0; i < t.length(); ) {
                    int next = Graphemes.next(t, i);
                    for (int k = i; k < next; k++) {
                        columns.add(col);
                    }
                    chars.append(t, i, next);
                    int wide = 0;
                    for (int k = i; k < next; k += Character.charCount(t.codePointAt(k))) {
                        wide += Widths.of(t.codePointAt(k));
                    }
                    col += Math.max(1, Math.min(2, wide));
                    i = next;
                }
                at = run.end();
            }
            columns.add(at);
            boolean breaks = row + 1 < rows;
            if (breaks) {
                chars.append('\n');
                columns.add(at);
            }
            var shown = chars.toString();
            if (cursor.isPresent() && cursor.get().row() == row) {
                int c = cursor.get().column();
                int k = 0;
                while (k < shown.length() - (breaks ? 1 : 0) && columns.get(k) < c) {
                    k++;
                }
                caret = base + k;
            }
            float cw = m.width();
            runs(shown, base, breaks, k -> columns.get(Math.min(k, columns.size() - 1)) * cw, inner.x(),
                    inner.y() + row * m.height(), m.height(), out);
            base += shown.length();
        }
        return new AccessText(out, caret, caret);
    }

    /** Where index {@code k} of a row's text stands, from the row's left. */
    @FunctionalInterface
    interface CaretX {
        float at(int k);
    }

    /**
     * The runs of one row: {@code row}'s characters, the last a line break when {@code breaks}, cut every
     * {@value AccessText#RUN_LIMIT} characters.
     */
    static void runs(String row, int start, boolean breaks, CaretX x, float left, float top, float height,
                     List<AccessText.Run> out) {
        var starts = new ArrayList<Integer>();
        int text = row.length() - (breaks ? 1 : 0);
        for (int i = 0; i < text; i = character(row, i)) {
            starts.add(i);
        }
        if (breaks) {
            starts.add(text);
        }
        int n = starts.size();
        if (n == 0) {
            out.add(new AccessText.Run(start, "", new int[0], new float[0], new float[0], new int[0],
                    new Rect(left + x.at(0), top, 0, height)));
            return;
        }
        var xs = new float[n + 1];
        for (int i = 0; i < n; i++) {
            xs[i] = x.at(starts.get(i));
        }
        xs[n] = x.at(text);
        for (int c0 = 0; c0 < n; c0 += AccessText.RUN_LIMIT) {
            int c1 = Math.min(n, c0 + AccessText.RUN_LIMIT);
            int from = starts.get(c0);
            int to = c1 < n ? starts.get(c1) : row.length();
            var lengths = new int[c1 - c0];
            var positions = new float[c1 - c0];
            var widths = new float[c1 - c0];
            var words = new ArrayList<Integer>();
            for (int i = c0; i < c1; i++) {
                int s = starts.get(i);
                int e = i + 1 < n ? starts.get(i + 1) : row.length();
                lengths[i - c0] = e - s;
                positions[i - c0] = xs[i] - xs[c0];
                widths[i - c0] = breaks && i == n - 1 ? 0 : Math.max(0, xs[i + 1] - xs[i]);
                boolean word = Graphemes.isWord(row.codePointAt(s));
                boolean before = s > 0 && Graphemes.isWord(row.codePointBefore(s));
                if (word && !before) {
                    words.add(i - c0);
                }
            }
            float right = c1 < n ? xs[c1] : xs[n];
            out.add(new AccessText.Run(start + from, row.substring(from, to), lengths, positions, widths,
                    words.stream().mapToInt(Integer::intValue).toArray(),
                    new Rect(left + xs[c0], top, Math.max(0, right - xs[c0]), height)));
        }
    }

    /**
     * Where the character at {@code i} ends: the grapheme's end, or the code point's when the grapheme is longer than
     * {@value #CHARACTER_LIMIT} chars, so a character is at most 255 bytes of UTF-8.
     */
    private static int character(String row, int i) {
        int next = Graphemes.next(row, i);
        return next - i <= CHARACTER_LIMIT ? next : i + Character.charCount(row.codePointAt(i));
    }

    /** The longest character, in chars: three bytes of UTF-8 at most each, within 255. */
    static final int CHARACTER_LIMIT = 63;

    private static String cut(String text) {
        return text.length() <= AccessTree.TEXT_LIMIT ? text
                : text.substring(0, Graphemes.floor(text, AccessTree.TEXT_LIMIT));
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object o) {
        return (T) o;
    }
}
