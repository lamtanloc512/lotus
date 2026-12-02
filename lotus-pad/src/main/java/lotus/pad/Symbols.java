package lotus.pad;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 * The two symbol pickers, fed by the language servers: Go to Symbol in File (⇧⌘O, the active document's
 * {@code documentSymbol}) and Go to Symbol in Project (⌘T, {@code workspace/symbol}, which the servers filter).
 * A bar above the editor ({@link Pad.Panel#SYMBOLS}) with a text field and a list under it; ↑ ↓ choose a row,
 * Enter or a click jumps there through {@link Code.GoTo} (so Go Back returns) and closes the bar. State, update
 * and view are pure; the servers are asked in commands, through {@link LanguagePort}.
 *
 * <p>An answer carries the picker's id (and, for a file, the document and text it was asked for), so one that
 * arrives after the bar closed, reopened, or moved on changes nothing.
 */
final class Symbols {

    private Symbols() {
    }

    /** The most rows a list holds. */
    static final int MAX_ROWS = 50;

    /** How many rows the bar draws at once: the window follows the chosen row. */
    static final int SHOWN = 12;

    /** How long typing rests before the servers are asked for the project's symbols. */
    static final Duration PROJECT_REST = Duration.ofMillis(200);

    /** What a picker lists symbols of. */
    sealed interface Scope permits InFile, InProject {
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

    /** The project, through every running server. */
    record InProject() implements Scope {
    }

    /** What the list has. */
    sealed interface Load permits Idle, Loading, Ready, Failed {
        /** The symbols the list holds now, before filtering. */
        List<Lsp.Symbol> shown();
    }

    /** Nothing asked: the field is empty. */
    record Idle() implements Load {
        @Override
        public List<Lsp.Symbol> shown() {
            return List.of();
        }
    }

    /**
     * The servers are asked for {@code query} ("" for a file's symbols); {@code shown} is the last answer, kept on
     * screen meanwhile.
     */
    record Loading(String query, List<Lsp.Symbol> shown) implements Load {
        Loading {
            Objects.requireNonNull(query, "query");
            shown = List.copyOf(shown);
        }
    }

    /** The servers answered {@code query} with {@code shown}. */
    record Ready(String query, List<Lsp.Symbol> shown) implements Load {
        Ready {
            Objects.requireNonNull(query, "query");
            shown = List.copyOf(shown);
        }
    }

    /** The servers could not answer {@code query}; the list says why and the bar stays open. */
    record Failed(String query, String message) implements Load {
        Failed {
            Objects.requireNonNull(query, "query");
            Objects.requireNonNull(message, "message");
        }

        @Override
        public List<Lsp.Symbol> shown() {
            return List.of();
        }
    }

    /**
     * The picker's state. It is live while {@link Pad.Model#panel()} is {@link Pad.Panel#SYMBOLS}; otherwise it only
     * remembers the last {@code id}, so a late answer to an earlier bar cannot match a later one.
     *
     * @param id       counts the bars opened
     * @param scope    what it lists
     * @param typed    the field's text
     * @param rev      counts the edits of the text, so a rest that came after an earlier edit is told from the last
     * @param selected the chosen row of {@link #rows}
     * @param load     what the list has
     * @param enter    Enter was pressed while the rows were not for the typed text: it goes to the first row of the
     *                 answer for that text when it arrives, and is forgotten if the text changes or the bar closes
     */
    record Picker(int id, Scope scope, String typed, int rev, int selected, Load load, boolean enter) {
        Picker {
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(typed, "typed");
            Objects.requireNonNull(load, "load");
        }

        Picker(int id, Scope scope, String typed, int rev, int selected, Load load) {
            this(id, scope, typed, rev, selected, load, false);
        }

        /** No bar was ever opened. */
        static final Picker IDLE = new Picker(0, new InProject(), "", 0, 0, new Idle());

        /** The text edited to {@code t}: the first row chosen again. */
        Picker typed(String t) {
            return new Picker(id, scope, t, rev + 1, 0, load, false);
        }

        Picker selected(int i) {
            return new Picker(id, scope, typed, rev, i, load, enter);
        }

        /** An answer in: the first row chosen again, and a remembered Enter spent. */
        Picker load(Load l) {
            return new Picker(id, scope, typed, rev, 0, l, false);
        }

        /** A question out: the chosen row and a remembered Enter stay. */
        Picker asking(Load l) {
            return new Picker(id, scope, typed, rev, selected, l, enter);
        }

        /** Enter pressed now, to be done when the answer for the typed text comes. */
        Picker entered() {
            return new Picker(id, scope, typed, rev, selected, load, true);
        }

        /**
         * Whether the rows are the answer for the text now typed: always for a file (filtered here), for the project
         * when the last answer was asked of exactly this text (or nothing is typed). A project list that is not fresh
         * shows the last answer meanwhile, but nothing may jump to it.
         */
        boolean fresh() {
            var query = typed.strip();
            return scope instanceof InFile || switch (load) {
                case Idle _ -> query.isEmpty();
                case Loading _ -> false;
                case Ready r -> r.query().equals(query);
                case Failed f -> f.query().equals(query);
            };
        }

        /**
         * What the list shows: a file's symbols filtered and ranked by the typed text (document order when it is
         * empty), the project's as the servers answered; at most {@link #MAX_ROWS}.
         */
        List<Lsp.Symbol> rows() {
            return scope instanceof InFile ? Search.symbols(load.shown(), typed, MAX_ROWS)
                    : load.shown().stream().limit(MAX_ROWS).toList();
        }
    }

    /** Messages of the symbol pickers. */
    sealed interface Msg extends Pad.Msg permits ShowInFile, ShowInProject, Typed, Move, Pick, Confirm, Due,
            FileAnswer, ProjectAnswer {
    }

    /** Open Go to Symbol in File (⇧⌘O). */
    record ShowInFile() implements Msg {
    }

    /** Open Go to Symbol in Project (⌘T). */
    record ShowInProject() implements Msg {
    }

    /** The field's text changed. */
    record Typed(String text) implements Msg {
    }

    /** Move the chosen row by {@code delta}, wrapping round. */
    record Move(int delta) implements Msg {
    }

    /** Jump to {@code symbol}, the row that was clicked (not its index: the rows may have changed since it was drawn). */
    record Pick(Lsp.Symbol symbol) implements Msg {
        public Pick {
            Objects.requireNonNull(symbol, "symbol");
        }
    }

    /** Jump to the chosen row (Enter). */
    record Confirm() implements Msg {
    }

    /** {@link #PROJECT_REST} passed since the field of bar {@code id} was edited to its revision {@code rev}. */
    record Due(int id, int rev) implements Msg {
    }

    /** The symbols of document {@code doc}, as its {@code text} was, for bar {@code id}. */
    record FileAnswer(int id, int doc, String text, Result<List<Lsp.Symbol>> symbols) implements Msg {
    }

    /** The project's symbols matching {@code query}, for bar {@code id}. */
    record ProjectAnswer(int id, String query, Result<List<Lsp.Symbol>> symbols) implements Msg {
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
                var picker = new Picker(id, new InFile(d.id(), text), "", 0, 0, new Loading("", List.of()));
                yield Next.of(opened(m, picker), Cmd.perform(() -> port.documentSymbols(file),
                        r -> new FileAnswer(id, d.id(), text, r)));
            }
            case ShowInProject() -> {
                if (m.harness().view() != Harness.View.EDITOR) {
                    yield Next.of(m);
                }
                if (!port.running()) {
                    yield Toasts.show(m, Kit.Tone.INFO, "No language server running",
                            "A file of a language with a server must be open first; then search the project's symbols.");
                }
                yield Next.of(opened(m, new Picker(p.id() + 1, new InProject(), "", 0, 0, new Idle())));
            }
            case Typed(var raw) -> {
                var text = raw.replace("\n", "").replace("\r", "");
                if (!open || p.typed().equals(text)) {
                    yield Next.of(m);
                }
                if (p.scope() instanceof InFile) {
                    yield Next.of(m.code(m.code().symbols(p.typed(text))));
                }
                if (text.isBlank()) { // nothing to ask: the hint again, and an answer on its way is dropped
                    yield Next.of(m.code(m.code().symbols(p.typed(text).load(new Idle()))));
                }
                var edited = p.typed(text);
                yield Next.of(m.code(m.code().symbols(edited)), Cmd.after(PROJECT_REST, new Due(p.id(), edited.rev())));
            }
            case Move(var delta) -> {
                int n = p.rows().size();
                yield Next.of(!open || n == 0 ? m
                        : m.code(m.code().symbols(p.selected(Math.floorMod(p.selected() + delta, n)))));
            }
            case Pick(var symbol) -> open && p.fresh() ? jump(m, symbol, env) : Next.of(m);
            case Confirm() -> {
                if (!open) {
                    yield Next.of(m);
                }
                var rows = p.rows();
                if (p.fresh()) {
                    yield p.selected() < rows.size() ? jump(m, rows.get(p.selected()), env) : Next.of(m);
                }
                yield p.typed().isBlank() ? Next.of(m) : Next.of(m.code(m.code().symbols(p.entered())));
            }
            case Due(var id, var rev) -> {
                var query = p.typed().strip();
                boolean current = open && p.id() == id && p.rev() == rev && p.scope() instanceof InProject
                        && !query.isEmpty() && !asked(p.load(), query);
                if (!current) {
                    yield Next.of(m); // typing went on, or the bar is gone: a later rest asks
                }
                yield Next.of(m.code(m.code().symbols(p.asking(new Loading(query, p.load().shown())))),
                        Cmd.perform(() -> port.workspaceSymbols(query), r -> new ProjectAnswer(id, query, r)));
            }
            case FileAnswer(var id, var doc, var text, var symbols) -> {
                boolean current = open && p.id() == id && p.scope() instanceof InFile
                        && m.doc().filter(d -> d.id() == doc && d.text().equals(text)).isPresent();
                if (!current) {
                    yield Next.of(m);
                }
                yield symbols.fold(
                        list -> Next.<Pad.Model, Pad.Msg>of(m.code(m.code().symbols(p.load(new Ready("", list))))),
                        e -> Toasts.show(closed(m), Kit.Tone.ERROR, "Could not list the symbols", e));
            }
            case ProjectAnswer(var id, var query, var symbols) -> {
                boolean current = open && p.id() == id && p.scope() instanceof InProject
                        && p.load() instanceof Loading l && l.query().equals(query) && p.typed().strip().equals(query);
                if (!current) {
                    yield Next.of(m);
                }
                yield symbols.fold(
                        list -> {
                            var answered = p.load(new Ready(query, list.stream().limit(MAX_ROWS).toList()));
                            var first = answered.rows();
                            return p.enter() && !first.isEmpty() ? jump(m, first.getFirst(), env)
                                    : Next.<Pad.Model, Pad.Msg>of(m.code(m.code().symbols(answered)));
                        },
                        e -> Next.of(m.code(m.code().symbols(p.load(new Failed(query, e))))));
            }
        };
    }

    private static boolean asked(Load load, String query) {
        return switch (load) {
            case Idle _ -> false;
            case Loading l -> l.query().equals(query);
            case Ready r -> r.query().equals(query);
            case Failed _ -> false; // the same text asks again
        };
    }

    private static Pad.Model opened(Pad.Model m, Picker picker) {
        return m.panel(Pad.Panel.SYMBOLS).code(m.code().symbols(picker)).notice("");
    }

    private static Pad.Model closed(Pad.Model m) {
        return m.panel(Pad.Panel.NONE);
    }

    /** Closes the bar and goes to {@code symbol}. */
    private static Next<Pad.Model, Pad.Msg> jump(Pad.Model m, Lsp.Symbol symbol, Pad.Env env) {
        var at = symbol.at();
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
        boolean inFile = p.scope() instanceof InFile;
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
        var hint = p.typed().isEmpty() ? inFile ? "Go to symbol in file…" : "Go to symbol in project…" : "";
        var field = ui.stack(ui.column(k.text(hint, Type.SM).color(t.mutedForeground()).maxLines(1))
                .padding(Insets.of(0, 0, 0, 6)), editor);
        var framed = ui.row(field.grow(1)).align(Align.CENTER).height(t.space(9))
                .padding(Insets.symmetric(0, t.space(2.5)))
                .radius(t.radiusMd()).border(1, t.input())
                .background(t.darkMode() ? t.input().withAlpha(0.3) : Color.TRANSPARENT).shadow(k.shadowXs());

        boolean searching = p.load() instanceof Loading || !p.fresh();
        var status = rows.isEmpty() ? "" : searching ? "Searching…" : rows.size() + (rows.size() == 1 ? " symbol" : " symbols");
        var list = new ArrayList<Node.Keyed<Pad.Msg>>();
        for (int i = first; i < first + n; i++) {
            list.add(row(rows.get(i), i == p.selected(), inFile, m.root(), k).key(i));
        }
        Node<Pad.Msg> body = rows.isEmpty() ? k.muted(empty(m, p)) : ui.column(list).gap(t.space(0.25f));
        return ui.column(
                        ui.row(framed.grow(1), k.text(status, Type.XS).color(t.mutedForeground()).maxLines(1),
                                        k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                                .gap(t.space(2)).align(Align.CENTER),
                        body)
                .gap(t.space(2));
    }

    /** What the list says when it has no rows. */
    private static String empty(Pad.Model m, Picker p) {
        boolean inFile = p.scope() instanceof InFile;
        return switch (p.load()) {
            case Idle _ -> p.typed().isBlank() ? "Type a name to search the symbols of the project" : "Searching…";
            case Loading _ -> inFile ? "Loading symbols…" : "Searching…";
            case Ready _ when !p.fresh() -> "Searching…";
            case Ready _ when starting(m, p) -> inFile ? "The language server for this file is still starting; try again in a moment"
                    : "A language server is still starting; try again in a moment";
            case Ready r -> r.shown().isEmpty() && inFile ? "No symbols in this file" : "No symbol matches";
            case Failed f -> "Could not search the symbols: " + f.message();
        };
    }

    /** Whether a server that would answer this picker is still starting, by the states the servers reported. */
    private static boolean starting(Pad.Model m, Picker p) {
        var language = p.scope() instanceof InFile f ? m.doc().filter(d -> d.id() == f.doc()).flatMap(Pad.Doc::path)
                .map(path -> Languages.of(path.getFileName().toString()).name().toLowerCase(java.util.Locale.ROOT)) : Optional.<String>empty();
        return m.code().status().entrySet().stream()
                .filter(e -> language.isEmpty() || e.getKey().equalsIgnoreCase(language.get()) || language.get().startsWith(e.getKey()))
                .anyMatch(e -> Lsp.Status.stateOf(e.getValue()) == Lsp.ServerState.STARTING);
    }

    private static Node<Pad.Msg> row(Lsp.Symbol s, boolean chosen, boolean inFile, Path root, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
        if (inFile && s.depth() > 0) {
            parts.add(ui.row().width(s.depth() * t.space(3)).key("indent"));
        }
        parts.add(k.icon(icon(s.kind()), 14).color(color(s.kind(), t)).key("kind"));
        parts.add(k.text(s.name(), Type.SM).fontFamily(t.fonts().mono()).color(t.foreground()).maxLines(1).key("name"));
        if (!s.container().isEmpty()) {
            parts.add(k.text(s.container(), Type.XS).color(t.mutedForeground()).maxLines(1).key("container"));
        }
        parts.add(ui.spacer().key("gap"));
        if (!inFile) {
            var shown = s.at().file().startsWith(root) ? root.relativize(s.at().file()) : s.at().file();
            parts.add(k.text(shown + ":" + (s.at().span().start().line() + 1), Type.XS).color(t.mutedForeground())
                    .maxLines(1).key("path"));
        }
        var row = ui.row(parts).gap(t.space(2)).align(Align.CENTER).height(ROW)
                .padding(Insets.symmetric(0, t.space(2))).radius(t.radiusMd())
                .hover(Style.empty().background(t.accent())).active(Style.empty().background(k.pressed()))
                .onPress(new Pick(s));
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
