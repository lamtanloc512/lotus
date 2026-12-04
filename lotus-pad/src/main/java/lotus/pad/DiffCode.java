package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.Diff;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Kit;
import lotus.kit.SyntaxTheme;
import lotus.kit.Type;

/**
 * The editor's syntax colours for diff rows, with separate lexer state on the old and new sides of each hunk, in the
 * code font at {@code size} points ({@code 0}: the type scale's small size, as cards in the conversation use).
 */
record DiffCode(SyntaxTheme syntax, Highlighter lexer, float size) {

    /** Which line numbers and syntax state to draw for a diff row. */
    enum Layout {
        UNIFIED, BEFORE, AFTER
    }

    static DiffCode of(String path, SyntaxTheme syntax) {
        return of(path, syntax, 0);
    }

    /** At the code size {@code size}, as editors draw code. */
    static DiffCode of(String path, SyntaxTheme syntax, float size) {
        return new DiffCode(syntax, Languages.highlighter(Languages.of(path), syntax), size);
    }

    Color page(Kit<Pad.Msg> k) {
        return syntax.background().orElse(k.theme().muted());
    }

    List<Node.Box<Pad.Msg>> rows(List<Diff.Line> lines, int limit, Kit<Pad.Msg> k) {
        return rows(lines.subList(0, Math.min(lines.size(), limit)), Layout.UNIFIED, k);
    }

    /** Draw a hunk or one projection of it, in source order. */
    List<Node.Box<Pad.Msg>> rows(List<Diff.Line> lines, Layout layout, Kit<Pad.Msg> k) {
        int before = Highlighter.START;
        int after = Highlighter.START;
        var rows = new ArrayList<Node.Box<Pad.Msg>>();
        var ink = syntax.foreground().orElse(k.theme().foreground());
        for (var line : lines) {
            if (layout == Layout.BEFORE && line.kind() == Diff.Kind.ADDED
                    || layout == Layout.AFTER && line.kind() == Diff.Kind.REMOVED) {
                continue;
            }
            var source = line.text().replace("\t", "    ");
            var tokens = lexer.line(source, layout == Layout.BEFORE || line.kind() == Diff.Kind.REMOVED
                    ? before : after);
            if (line.kind() == Diff.Kind.SAME && layout != Layout.AFTER) {
                before = layout == Layout.BEFORE || before == after ? tokens.end() : lexer.line(source, before).end();
            } else if (line.kind() == Diff.Kind.REMOVED) {
                before = tokens.end();
            }
            if (line.kind() != Diff.Kind.REMOVED && layout != Layout.BEFORE) {
                after = tokens.end();
            }
            rows.add(HarnessView.diffLine(line, code(source, tokens.tokens(), ink, k), layout, size, k));
        }
        return List.copyOf(rows);
    }

    private Node<Pad.Msg> code(String source, List<Highlighter.Token> tokens, Color ink, Kit<Pad.Msg> k) {
        if (tokens.isEmpty()) {
            return sized(k.text(source, Type.XS).fontFamily(k.theme().fonts().mono()).color(ink).maxLines(1).grow(1));
        }
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        int from = 0;
        for (var token : tokens) {
            if (from < token.start()) {
                parts.add(run(source.substring(from, token.start()), ink, Style.empty(), k).key(from));
            }
            parts.add(run(source.substring(token.start(), token.end()), ink, token.style(), k).key(token.start()));
            from = token.end();
        }
        if (from < source.length()) {
            parts.add(run(source.substring(from), ink, Style.empty(), k).key(from));
        }
        return k.ui().row(parts).grow(1).giveUp(1).clip();
    }

    private Node.Text<Pad.Msg> run(String source, Color ink, Style style, Kit<Pad.Msg> k) {
        return sized(k.text(source, Type.XS).fontFamily(k.theme().fonts().mono()).color(ink).style(style).noWrap());
    }

    private Node.Text<Pad.Msg> sized(Node.Text<Pad.Msg> text) {
        return size > 0 ? text.fontSize(size).lineHeight(LINE) : text;
    }

    /** The line height of code at a size of its own, as editors space it. */
    static final float LINE = 1.5f;
}
