package lotus.pad;

import java.util.ArrayList;
import java.util.Map;
import java.util.function.Function;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * What the pickers share: a framed one-line field whose Up, Down, Enter and Escape the program takes, and a list
 * that draws a window of its rows and follows the chosen one. The symbol pickers and the command palette are
 * built on it. Pure functions of their arguments.
 */
final class Picking {

    private Picking() {
    }

    /** How many rows a list draws at once. */
    static final int SHOWN = 12;

    /** One row of a list. */
    @FunctionalInterface
    interface Row {
        /** The row for item {@code index}, drawn as the chosen one when {@code chosen}. */
        Node<Pad.Msg> at(int index, boolean chosen);
    }

    /** The first row a window of {@link #SHOWN} draws when the list has {@code size} rows and row {@code selected} is chosen. */
    static int first(int size, int selected) {
        int n = Math.min(SHOWN, size);
        return Math.clamp(selected - n + 1, 0, Math.max(0, size - n));
    }

    /** How many rows a list of {@code size} rows draws. */
    static int drawn(int size) {
        return Math.min(SHOWN, size);
    }

    /**
     * The field of a picker: {@code typed} in a framed line that takes focus when it appears, {@code hint} in the
     * muted colour while it is empty, and {@code captures} (key to message) taken from the editor before it
     * handles the key.
     *
     * @param key names the field, so the runtime keeps its caret by it
     */
    static Node.Box<Pad.Msg> field(Kit<Pad.Msg> k, String typed, String hint, Function<String, Pad.Msg> onTyped,
                               Map<String, Pad.Msg> captures, String key) {
        var ui = k.ui();
        var t = k.theme();
        float line = t.size(Type.SM) * Type.SM.leading();
        var editor = ui.editor(typed, onTyped).lineNumbers(false).autofocus(true)
                .style(Style.empty().fontFamily(t.fonts().sans()).fontSize(t.size(Type.SM)).lineHeight(Type.SM.leading())
                        .color(t.foreground()).background(Color.TRANSPARENT).height(line))
                .captures(captures)
                .key(key);
        var shown = typed.isEmpty() ? hint : "";
        var field = ui.stack(ui.column(k.text(shown, Type.SM).color(t.mutedForeground()).maxLines(1))
                .padding(Insets.of(0, 0, 0, 6)), editor);
        return ui.row(field.grow(1)).align(Align.CENTER).height(t.space(9))
                .padding(Insets.symmetric(0, t.space(2.5)))
                .radius(t.radiusMd()).border(1, t.input())
                .background(t.darkMode() ? t.input().withAlpha(0.3) : Color.TRANSPARENT).shadow(k.shadowXs());
    }

    /** The window of rows of a list of {@code size} rows with row {@code selected} chosen, one {@code row} each. */
    static Node.Box<Pad.Msg> list(Kit<Pad.Msg> k, int size, int selected, Row row) {
        int first = first(size, selected);
        var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = first; i < first + drawn(size); i++) {
            rows.add(row.at(i, i == selected).key(i));
        }
        return k.ui().column(rows).gap(k.theme().space(0.25f));
    }
}
