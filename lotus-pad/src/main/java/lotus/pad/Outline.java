package lotus.pad;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * The outline: a page of the sidebar, beside the files, git and search, that lists the symbols of the file the editor
 * shows as their tree, as the language server answers {@code textDocument/documentSymbol}. The symbol the caret is in
 * is lit; a press on a row goes to it ({@link Code.GoTo}, so Go Back returns); a symbol that holds others folds. The
 * editor's breadcrumbs ({@link Toolbar}) read the same outline.
 *
 * <p>It follows the editor: once the shown text rests ({@link #REST}) and it is not the text the list was made for,
 * the server is asked again; meanwhile the last rows stay. A server still starting that answers with nothing is
 * asked again a little later ({@link #RETRY}). Nothing is asked while neither the page nor the breadcrumbs show.
 *
 * <p>State, rows, the caret's symbol and update are pure; the server is asked in commands, through
 * {@link LanguagePort}.
 */
final class Outline {

    private Outline() {
    }

    /** How long the text must rest before its outline is asked for. */
    static final Duration REST = Duration.ofMillis(400);

    /** How long to wait before asking again a server that is still starting and answered with nothing. */
    static final Duration RETRY = Duration.ofSeconds(2);

    // ---- the pure part ------------------------------------------------------------------------------

    /** What the page has, and for which document and text. */
    sealed interface Load permits Idle, Asking, Ready, Failed {
    }

    /** Nothing asked: no file, the page hidden, or a file no server serves. */
    record Idle() implements Load {
    }

    /**
     * Document {@code doc}'s outline is asked for, as its text is {@code text}; {@code shown} is what the page keeps
     * showing meanwhile (the last answer for this document, or nothing).
     */
    record Asking(int doc, Rope text, List<Lsp.Symbol> shown) implements Load {
        Asking {
            Objects.requireNonNull(text, "text");
            shown = List.copyOf(shown);
        }
    }

    /** The server answered {@code symbols} for document {@code doc} as its text was {@code text}. */
    record Ready(int doc, Rope text, List<Lsp.Symbol> symbols) implements Load {
        Ready {
            Objects.requireNonNull(text, "text");
            symbols = List.copyOf(symbols);
        }
    }

    /** The server could not answer for document {@code doc} as its text was {@code text}. */
    record Failed(int doc, Rope text, String message) implements Load {
        Failed {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * The outline page.
     *
     * @param shown     whether the sidebar shows this page
     * @param load      what it has
     * @param collapsed the symbols folded, by their {@link #key}
     */
    record State(boolean shown, Load load, Set<String> collapsed) {
        State {
            Objects.requireNonNull(load, "load");
            collapsed = Set.copyOf(collapsed);
        }

        static final State EMPTY = new State(false, new Idle(), Set.of());

        State shown(boolean s) {
            return new State(s, load, collapsed);
        }

        State load(Load l) {
            return new State(shown, l, collapsed);
        }

        State collapsed(Set<String> c) {
            return new State(shown, load, c);
        }

        /** Whether what it has is about document {@code doc} as its text is {@code text}. */
        boolean about(int doc, Rope text) {
            return switch (load) {
                case Idle _ -> false;
                case Asking a -> a.doc() == doc && a.text().equals(text);
                case Ready r -> r.doc() == doc && r.text().equals(text);
                case Failed f -> f.doc() == doc && f.text().equals(text);
            };
        }

        /** The symbols the page shows for document {@code doc}: the last answer about it, while a new one comes. */
        List<Lsp.Symbol> symbols(int doc) {
            return switch (load) {
                case Asking a when a.doc() == doc -> a.shown();
                case Ready r when r.doc() == doc -> r.symbols();
                default -> List.of();
            };
        }
    }

    /**
     * A row of the page.
     *
     * @param symbol the symbol
     * @param key    its {@link #key}
     * @param parent whether it holds other symbols
     * @param open   whether those show (a symbol that holds none is open)
     */
    record Row(Lsp.Symbol symbol, String key, boolean parent, boolean open) {
    }

    /**
     * What folds and unfolds the symbol at {@code index} of {@code symbols} (a document's symbols in order, a child
     * deeper than its parent): the names of the symbols that hold it, outermost first, then its own, so a symbol keeps
     * its fold while the text around it changes. Pure.
     */
    static String key(List<Lsp.Symbol> symbols, int index) {
        var path = new ArrayList<String>();
        int depth = symbols.get(index).depth();
        path.add(symbols.get(index).name());
        for (int i = index - 1; i >= 0 && depth > 0; i--) {
            if (symbols.get(i).depth() < depth) {
                depth = symbols.get(i).depth();
                path.addFirst(symbols.get(i).name());
            }
        }
        return String.join("\u0000", path);
    }

    /**
     * The rows of {@code symbols} with those under a folded symbol left out. Pure. Laws ({@code OutlineLawsTest}):
     * with nothing folded every symbol is a row, in order; a row is never under a folded one; every symbol not under
     * a folded one is a row.
     */
    static List<Row> rows(List<Lsp.Symbol> symbols, Set<String> collapsed) {
        var out = new ArrayList<Row>();
        int hiddenBelow = Integer.MAX_VALUE; // the depth of the folded symbol whose children are being skipped
        for (int i = 0; i < symbols.size(); i++) {
            var s = symbols.get(i);
            if (s.depth() > hiddenBelow) {
                continue;
            }
            hiddenBelow = Integer.MAX_VALUE;
            var key = key(symbols, i);
            boolean parent = i + 1 < symbols.size() && symbols.get(i + 1).depth() > s.depth();
            boolean open = !parent || !collapsed.contains(key);
            out.add(new Row(s, key, parent, open));
            if (!open) {
                hiddenBelow = s.depth();
            }
        }
        return List.copyOf(out);
    }

    /**
     * The symbol the caret at {@code caret} is in: the deepest whose whole ({@link Lsp.Symbol#range}) holds it, else,
     * when none does (a server that gives names alone), the last whose name starts at or before it. Pure. Laws
     * ({@code OutlineLawsTest}): when a symbol holds the caret the one chosen does and none deeper does.
     */
    static Optional<Lsp.Symbol> current(List<Lsp.Symbol> symbols, Lsp.Pos caret) {
        Lsp.Symbol inside = null;
        Lsp.Symbol before = null;
        for (var s : symbols) {
            if (holds(s.range(), caret) && (inside == null || s.depth() >= inside.depth())) {
                inside = s;
            }
            if (s.at().span().start().compareTo(caret) <= 0) {
                before = s;
            }
        }
        return Optional.ofNullable(inside != null ? inside : before);
    }

    /**
     * The symbols from the outermost down to the one the caret at {@code caret} is in ({@link #current}): each the
     * nearest symbol before the next one that is one level shallower. Empty when the caret is in none. Pure. Laws
     * ({@code OutlineLawsTest}): the last is {@link #current}; the depths go up by one from the first; each comes
     * before the next in {@code symbols}.
     */
    static List<Lsp.Symbol> path(List<Lsp.Symbol> symbols, Lsp.Pos caret) {
        var here = current(symbols, caret);
        if (here.isEmpty()) {
            return List.of();
        }
        var out = new ArrayList<Lsp.Symbol>();
        var next = here.get();
        out.add(next);
        for (int i = symbols.indexOf(next) - 1; i >= 0 && next.depth() > 0; i--) {
            var s = symbols.get(i);
            if (s.depth() == next.depth() - 1) {
                out.add(s);
                next = s;
            }
        }
        return List.copyOf(out.reversed());
    }

    static boolean holds(Lsp.Span span, Lsp.Pos at) {
        return span.start().compareTo(at) <= 0 && at.compareTo(span.end()) <= 0;
    }

    // ---- messages ------------------------------------------------------------------------------------

    /** Messages of the outline page. */
    sealed interface Msg extends Pad.Msg permits Show, Due, Listed, Go, Fold, FoldAll {
    }

    /** Show the outline page in the sidebar. */
    record Show() implements Msg {
    }

    /** Document {@code doc}'s text rested on {@code text}: ask, if nothing changed since. */
    record Due(int doc, Rope text) implements Msg {
    }

    /** The server's outline of document {@code doc} as its text was {@code text}. */
    record Listed(int doc, Rope text, Result<List<Lsp.Symbol>> symbols) implements Msg {
    }

    /** Go to {@code symbol}. */
    record Go(Lsp.Symbol symbol) implements Msg {
        Go {
            Objects.requireNonNull(symbol, "symbol");
        }
    }

    /** Fold or unfold the symbol with key {@code key}. */
    record Fold(String key) implements Msg {
    }

    /** Fold every symbol that holds others ({@code true}), or unfold them all. */
    record FoldAll(boolean fold) implements Msg {
    }

    /** Whether {@code msg} comes from work in the background, not from the user. */
    static boolean background(Msg msg) {
        return msg instanceof Due || msg instanceof Listed;
    }

    // ---- update --------------------------------------------------------------------------------------

    static State state(Pad.Model m) {
        return m.projects().outline();
    }

    static Pad.Model with(Pad.Model m, State s) {
        return m.projects(m.projects().outline(s));
    }

    /** The document the page lists: the editor's, when a server serves it. */
    private static Optional<Pad.Doc> listed(Pad.Model m, Pad.Env env) {
        return m.doc().filter(d -> Code.served(d, env));
    }

    /**
     * After each message: while the page or the editor's breadcrumbs ({@link Toolbar}) show and the outline is not
     * about the shown document's text, ask for it once the text rests. Nothing while neither shows.
     */
    static Next<Pad.Model, Pad.Msg> follow(Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
        var m = next.state();
        var s = state(m);
        if (!wanted(m)) {
            return next;
        }
        var d = listed(m, env);
        if (d.isEmpty()) {
            return s.load() instanceof Idle ? next : Next.of(with(m, s.load(new Idle())), next.cmd());
        }
        var doc = d.get();
        if (s.about(doc.id(), doc.text())) {
            return next;
        }
        var asking = s.load(new Asking(doc.id(), doc.text(), s.symbols(doc.id())));
        return Next.of(with(m, asking), next.cmd().combine(Cmd.after(REST, new Due(doc.id(), doc.text()))));
    }

    /** Whether the Editor view shows the outline: its page in the sidebar, or the editors' breadcrumbs. */
    private static boolean wanted(Pad.Model m) {
        return m.harness().view() == Harness.View.EDITOR && (state(m).shown() && m.sidebar() || Toolbar.crumbs(m));
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
        var s = state(m);
        return switch (msg) {
            case Show() -> {
                var shown = m.sidebar(true).harness(m.harness().view(Harness.View.EDITOR));
                shown = ProjectSearch.with(shown.projects(shown.projects().panel(shown.projects().panel().shown(false))),
                        ProjectSearch.state(shown).shown(false));
                yield Next.of(with(shown, s.shown(true)));
            }
            case Due(var doc, var text) -> {
                var d = listed(m, env).filter(x -> x.id() == doc && x.text().equals(text));
                if (!wanted(m) || d.isEmpty() || !(s.load() instanceof Asking a) || a.doc() != doc
                        || !a.text().equals(text)) {
                    yield Next.of(m); // typed on since, another file, or hidden since: its own rest asks
                }
                var file = d.get().path().orElseThrow();
                var port = env.languages();
                yield Next.of(m, Cmd.perform(() -> port.documentSymbols(file), r -> new Listed(doc, text, r)));
            }
            case Listed(var doc, var text, var symbols) -> {
                if (!(s.load() instanceof Asking a) || a.doc() != doc || !a.text().equals(text)) {
                    yield Next.of(m);
                }
                var file = m.docs().stream().filter(t -> t.id() == doc).findFirst().flatMap(Pad.Tab::path);
                yield symbols.fold(list -> {
                    if (list.isEmpty() && Symbols.starting(m, file)) { // the server is still loading: ask again
                        return Next.<Pad.Model, Pad.Msg>of(m, Cmd.after(RETRY, new Due(doc, text)));
                    }
                    return Next.<Pad.Model, Pad.Msg>of(with(m, s.load(new Ready(doc, text, list))));
                }, e -> Next.of(with(m, s.load(new Failed(doc, text, e)))));
            }
            case Go(var symbol) -> Code.update(m, new Code.GoTo(symbol.at().file(), symbol.at().span()), env);
            case Fold(var key) -> {
                var folded = new HashSet<>(s.collapsed());
                if (!folded.remove(key)) {
                    folded.add(key);
                }
                yield Next.of(with(m, s.collapsed(folded)));
            }
            case FoldAll(var fold) -> {
                if (!fold) {
                    yield Next.of(with(m, s.collapsed(Set.of())));
                }
                var symbols = m.doc().map(d -> s.symbols(d.id())).orElse(List.of());
                var keys = new HashSet<>(s.collapsed());
                for (var row : rows(symbols, Set.of())) {
                    if (row.parent()) {
                        keys.add(row.key());
                    }
                }
                yield Next.of(with(m, s.collapsed(keys)));
            }
        };
    }

    // ---- view ----------------------------------------------------------------------------------------

    /** The page: a header with the file's name and the fold buttons, then the rows or what there is to say. */
    static Node<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var s = state(m);
        var doc = m.doc();
        var name = doc.map(Pad.Tab::name).orElse("");
        var header = ui.row(k.text("OUTLINE", Type.XS).fontWeight(FontWeight.SEMI_BOLD).color(t.mutedForeground())
                                .maxLines(1),
                        k.text(name, Type.XS).color(t.mutedForeground()).maxLines(1).grow(1),
                        k.iconButton(Icons.CHEVRONS_DOWN_UP, new FoldAll(true), Kit.Size.XS),
                        k.iconButton(Icons.CHEVRONS_UP_DOWN, new FoldAll(false), Kit.Size.XS))
                .gap(t.space(1.5f)).align(Align.CENTER).padding(Insets.symmetric(0, t.space(3))).height(t.space(9)); // as PadView.header
        if (doc.isEmpty()) {
            return ui.column(header, said(k, "Open a file to see its outline."));
        }
        var d = doc.get();
        var symbols = s.symbols(d.id());
        if (symbols.isEmpty()) {
            var why = switch (s.load()) {
                case Idle _ -> d.path().isEmpty() ? "An unsaved file has no outline."
                        : "No language server serves " + d.name() + ".";
                case Asking _ -> "Reading the outline…";
                case Ready _ -> "No symbols in this file.";
                case Failed f -> "Could not read the outline: " + f.message();
            };
            return ui.column(header, said(k, why));
        }
        var caret = Lsp.pos(d.text(), d.caret().index());
        var here = current(symbols, caret).orElse(null);
        var rows = rows(symbols, s.collapsed());
        var list = ui.column(ui.each(rows, r -> r.key() + "@" + r.symbol().at().span().start().line(), r -> {
            var sym = r.symbol();
            var guides = PadView.guides(k, sym.depth(), m.prefs().options().integer("outline_panel.indent_size"),
                    m.prefs().options().text("outline_panel.indent_guides.show").equals("always"));
            Node<Pad.Msg> mark = r.parent()
                    ? k.iconButton(r.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, new Fold(r.key()), Kit.Size.XS)
                    : ui.row().width(k.metrics(Kit.Size.XS).height());
            var icon = k.icon(Symbols.icon(sym.kind()), 14).color(Symbols.color(sym.kind(), t));
            var said = lotus.api.Access.of(lotus.api.Role.TREE_ITEM).level(sym.depth() + 1);
            var item = k.sidebarItem(ui.row(guides, mark, icon).gap(t.space(1.5f)).align(Align.CENTER),
                    sym.name(), "", sym == here, new Go(sym)).access(r.parent() ? said.expanded(r.open()) : said);
            return r.parent() ? item.onDoublePress(new Fold(r.key())) : item;
        })).padding(Insets.symmetric(t.space(1), t.space(2))).grow(1).scrollY()
                .access(lotus.api.Access.of(lotus.api.Role.TREE).label("Outline of " + name));
        return ui.column(header, list).grow(1);
    }

    private static Node<Pad.Msg> said(Kit<Pad.Msg> k, String text) {
        var t = k.theme();
        return k.ui().column(k.text(text, Type.SM).color(t.mutedForeground()))
                .padding(Insets.symmetric(t.space(2), t.space(3)));
    }
}
