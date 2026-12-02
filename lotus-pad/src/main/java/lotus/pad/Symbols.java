package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;

/**
 * The symbol picker, fed by the language servers: Go to Symbol in File (⇧⌘O, the active document's
 * {@code documentSymbol}). A bar above the editor ({@link Pad.Panel#SYMBOLS}) with a text field and a list under
 * it; ↑ ↓ choose a row, Enter or a click jumps there through {@link Code.GoTo} (so Go Back returns) and closes the
 * bar. State, update and view are pure; the server is asked in a command, through {@link LanguagePort}.
 *
 * <p>An answer carries the picker's id, the document and the text it was asked for, so one that arrives after the
 * bar closed, reopened, or moved on changes nothing.
 */
final class Symbols {

    private Symbols() {
    }

    /** The most rows a list holds. */
    static final int MAX_ROWS = 50;

    /** How many rows the bar draws at once: the window follows the chosen row. */
    static final int SHOWN = 12;

    /** What a picker lists symbols of. */
    sealed interface Scope permits InFile {
    }

    /**
     * One document, as it was when the symbols were asked for.
     *
     * @param doc  the document's id
     * @param text its text
     */
    record InFile(int doc, String text) implements Scope {
        InFile {
            Objects.requireNonNull(text, "text");
        }
    }

    /** What the list has. */
    sealed interface Load permits Loading, Ready {
        /** The symbols the list holds now, before filtering. */
        List<Lsp.Symbol> shown();
    }

    /** The server is asked for the symbols. */
    record Loading() implements Load {
        @Override
        public List<Lsp.Symbol> shown() {
            return List.of();
        }
    }

    /** The server answered with {@code shown}. */
    record Ready(List<Lsp.Symbol> shown) implements Load {
        Ready {
            shown = List.copyOf(shown);
        }
    }

    /**
     * The picker's state. It is live while {@link Pad.Model#panel()} is {@link Pad.Panel#SYMBOLS}; otherwise it only
     * remembers the last {@code id}, so a late answer to an earlier bar cannot match a later one.
     *
     * @param id       counts the bars opened
     * @param scope    what it lists
     * @param typed    the field's text
     * @param selected the chosen row of {@link #rows}
     * @param load     what the list has
     */
    record Picker(int id, Scope scope, String typed, int selected, Load load) {
        Picker {
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(typed, "typed");
            Objects.requireNonNull(load, "load");
        }

        /** No bar was ever opened. */
        static final Picker IDLE = new Picker(0, new InFile(-1, ""), "", 0, new Loading());

        /** The text edited to {@code t}: the first row chosen again. */
        Picker typed(String t) {
            return new Picker(id, scope, t, 0, load);
        }

        Picker selected(int i) {
            return new Picker(id, scope, typed, i, load);
        }

        /** An answer in: the first row chosen again. */
        Picker load(Load l) {
            return new Picker(id, scope, typed, 0, l);
        }

        /**
         * What the list shows: the symbols filtered and ranked by the typed text (document order when it is empty);
         * at most {@link #MAX_ROWS}.
         */
        List<Lsp.Symbol> rows() {
            return Search.symbols(load.shown(), typed, MAX_ROWS);
        }
    }

    /** Messages of the symbol pickers. */
    sealed interface Msg extends Pad.Msg permits ShowInFile, Typed, Move, Pick, Confirm, FileAnswer {
    }

    /** Open Go to Symbol in File (⇧⌘O). */
    record ShowInFile() implements Msg {
    }

    /** The field's text changed. */
    record Typed(String text) implements Msg {
    }

    /** Move the chosen row by {@code delta}, wrapping round. */
    record Move(int delta) implements Msg {
    }

    /** Jump to row {@code index} (a click). */
    record Pick(int index) implements Msg {
    }

    /** Jump to the chosen row (Enter). */
    record Confirm() implements Msg {
    }

    /** The symbols of document {@code doc}, as its {@code text} was, for bar {@code id}. */
    record FileAnswer(int id, int doc, String text, Result<List<Lsp.Symbol>> symbols) implements Msg {
    }

    // ---- update ------------------------------------------------------------------------------

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var port = env.languages();
        var p = m.code().symbols();
        boolean open = m.panel() == Pad.Panel.SYMBOLS;
        return switch (msg) {
            case ShowInFile() -> {
                if (m.harness().view() != Harness.View.EDITOR) {
                    yield Next.of(m);
                }
                var doc = m.doc().filter(d -> Code.served(d, env));
                if (doc.isEmpty()) {
                    yield Code.noServer(m);
                }
                var d = doc.get();
                var file = d.path().get();
                var text = d.text();
                int id = p.id() + 1;
                var picker = new Picker(id, new InFile(d.id(), text), "", 0, new Loading());
                yield Next.of(opened(m, picker), Cmd.perform(() -> port.documentSymbols(file),
                        r -> new FileAnswer(id, d.id(), text, r)));
            }
            case Typed(var raw) -> {
                var text = raw.replace("\n", "").replace("\r", "");
                if (!open || p.typed().equals(text)) {
                    yield Next.of(m);
                }
                yield Next.of(m.code(m.code().symbols(p.typed(text))));
            }
            case Move(var delta) -> {
                int n = p.rows().size();
                yield Next.of(!open || n == 0 ? m
                        : m.code(m.code().symbols(p.selected(Math.floorMod(p.selected() + delta, n)))));
            }
            case Pick(var index) -> open ? jump(m, p, index, env) : Next.of(m);
            case Confirm() -> open ? jump(m, p, p.selected(), env) : Next.of(m);
            case FileAnswer(var id, var doc, var text, var symbols) -> {
                boolean current = open && p.id() == id && m.doc().filter(d -> d.id() == doc && d.text().equals(text)).isPresent();
                if (!current) {
                    yield Next.of(m);
                }
                yield symbols.fold(
                        list -> Next.<Pad.Model, Pad.Msg>of(m.code(m.code().symbols(p.load(new Ready(list))))),
                        e -> Toasts.show(closed(m), Kit.Tone.ERROR, "Could not list the symbols", e));
            }
        };
    }

    private static Pad.Model opened(Pad.Model m, Picker picker) {
        return m.panel(Pad.Panel.SYMBOLS).code(m.code().symbols(picker)).notice("");
    }

    private static Pad.Model closed(Pad.Model m) {
        return m.panel(Pad.Panel.NONE);
    }

    /** Closes the bar and goes to row {@code index}; no such row: nothing happens. */
    private static Next<Pad.Model, Pad.Msg> jump(Pad.Model m, Picker p, int index, Pad.Env env) {
        var rows = p.rows();
        if (index < 0 || index >= rows.size()) {
            return Next.of(m);
        }
        var at = rows.get(index).at();
        return Code.update(closed(m), new Code.GoTo(at.file(), at.span()), env);
    }

    /**
     * {@code m} with the file picker closed when the document it lists is no longer the shown one as it was asked:
     * its text changed or another tab came up, so its rows would point at the wrong places.
     */
    static Pad.Model settle(Pad.Model m) {
        if (m.panel() != Pad.Panel.SYMBOLS || !(m.code().symbols().scope() instanceof InFile f)) {
            return m;
        }
        return m.doc().filter(d -> d.id() == f.doc() && d.text().equals(f.text())).isPresent() ? m : closed(m);
    }

    // ---- view --------------------------------------------------------------------------------

    /** How tall a row is. */
    private static final float ROW = 28;

    /** The bar above the editor: the field, and the rows under it. */
    static Node<Pad.Msg> bar(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var p = m.code().symbols();
        var rows = p.rows();
        int n = Math.min(SHOWN, rows.size());
        int first = Math.clamp(p.selected() - n + 1, 0, Math.max(0, rows.size() - n));

        float line = t.size(Type.SM) * Type.SM.leading();
        var editor = ui.editor(p.typed(), Typed::new).lineNumbers(false).autofocus(true)
                .style(Style.empty().fontFamily(t.fonts().sans()).fontSize(t.size(Type.SM)).lineHeight(Type.SM.leading())
                        .color(t.foreground()).background(Color.TRANSPARENT).height(line))
                .captures(Map.<String, Pad.Msg>of("up", new Move(-1), "down", new Move(1), "enter", new Confirm(),
                        "escape", new Pad.PanelClose()))
                .key("symbol-text");
        var hint = p.typed().isEmpty() ? "Go to symbol in file…" : "";
        var field = ui.stack(ui.column(k.text(hint, Type.SM).color(t.mutedForeground()).maxLines(1))
                .padding(Insets.of(0, 0, 0, 6)), editor);
        var framed = ui.row(field.grow(1)).align(Align.CENTER).height(t.space(9))
                .padding(Insets.symmetric(0, t.space(2.5)))
                .radius(t.radiusMd()).border(1, t.input())
                .background(t.darkMode() ? t.input().withAlpha(0.3) : Color.TRANSPARENT).shadow(k.shadowXs());

        var status = rows.isEmpty() ? "" : rows.size() + (rows.size() == 1 ? " symbol" : " symbols");
        var list = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = first; i < first + n; i++) {
            list.add(row(rows.get(i), i, i == p.selected(), k).key(i));
        }
        Node<Pad.Msg> body = rows.isEmpty() ? k.muted(empty(p)) : ui.column(list).gap(t.space(0.25f));
        return ui.column(
                        ui.row(framed.grow(1), k.text(status, Type.XS).color(t.mutedForeground()).maxLines(1),
                                        k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                                .gap(t.space(2)).align(Align.CENTER),
                        body)
                .gap(t.space(2));
    }

    /** What the list says when it has no rows. */
    private static String empty(Picker p) {
        return switch (p.load()) {
            case Loading _ -> "Loading symbols…";
            case Ready r -> r.shown().isEmpty() ? "No symbols in this file" : "No symbol matches";
        };
    }

    private static Node<Pad.Msg> row(Lsp.Symbol s, int index, boolean chosen, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        if (s.depth() > 0) {
            parts.add(ui.row().width(s.depth() * t.space(3)).key("indent"));
        }
        parts.add(k.icon(icon(s.kind()), 14).color(color(s.kind(), t)).key("kind"));
        parts.add(k.text(s.name(), Type.SM).fontFamily(t.fonts().mono()).color(t.foreground()).maxLines(1).key("name"));
        if (!s.container().isEmpty()) {
            parts.add(k.text(s.container(), Type.XS).color(t.mutedForeground()).maxLines(1).key("container"));
        }
        var row = ui.row(parts).gap(t.space(2)).align(Align.CENTER).height(ROW)
                .padding(Insets.symmetric(0, t.space(2))).radius(t.radiusMd())
                .hover(Style.empty().background(t.accent())).active(Style.empty().background(k.pressed()))
                .onPress(new Pick(index));
        return chosen ? row.background(t.accent()) : row;
    }

    /** The icon of a kind, from the kit's set. */
    static lotus.api.Icon icon(Lsp.SymbolKind kind) {
        return switch (kind) {
            case MODULE -> Icons.FOLDER;
            case CLASS -> Icons.FILE_CODE;
            case INTERFACE -> Icons.FILE_BRACES;
            case ENUM -> Icons.LIST;
            case FUNCTION -> Icons.BRACES;
            case CONSTRUCTOR -> Icons.ZAP;
            case FIELD -> Icons.HASH;
            case VARIABLE -> Icons.CIRCLE;
            case CONSTANT -> Icons.SQUARE;
            case OTHER -> Icons.DOT;
        };
    }

    private static Color color(Lsp.SymbolKind kind, Theme t) {
        return switch (kind) {
            case FUNCTION, CONSTRUCTOR -> t.info();
            case MODULE, CLASS, INTERFACE, ENUM -> t.warning();
            case FIELD, VARIABLE, CONSTANT -> t.success();
            case OTHER -> t.mutedForeground();
        };
    }
}
