package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import lotus.pad.Pad.Panel;

/** Lotuspad's view: only kit components and theme tokens. Pure. */
final class PadView {

    private PadView() {
    }

    static Node<Msg> view(Model m, Ui<Msg> ui, Theme t) {
        var k = new Kit<>(ui, t);
        var main = ui.column(tabs(m, k), panel(m, k), body(m, k), status(m, k)).grow(1);
        var root = m.sidebar() ? ui.row(sidebar(m, k), k.separatorVertical(), main) : ui.row(main);
        root = root.background(t.background())
                .onKey("mod-n", new Pad.NewDoc()).onKey("mod-o", new Pad.QuickShow()).onKey("mod-p", new Pad.QuickShow())
                .onKey("mod-s", new Pad.Save()).onKey("mod-shift-s", new Pad.SaveAsShow())
                .onKey("mod-w", new Pad.CloseActive()).onKey("mod-f", new Pad.FindShow())
                .onKey("mod-alt-f", new Pad.FindShow()).onKey("mod-g", new Pad.FindNext())
                .onKey("mod-shift-g", new Pad.FindPrev()).onKey("mod-b", new Pad.ToggleSidebar())
                .onKey("ctrl-tab", new Pad.Cycle(1)).onKey("ctrl-shift-tab", new Pad.Cycle(-1))
                .onKey("escape", new Pad.PanelClose());
        for (int i = 1; i <= 9; i++) {
            root = root.onKey("mod-" + i, new Pad.Show(i - 1));
        }
        return root;
    }

    // ---- folder panel ----------------------------------------------------------------------------

    record Row(Path path, boolean folder, int depth) {
    }

    private static Node<Msg> sidebar(Model m, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var rows = new ArrayList<Row>();
        walk(m, m.root(), 0, rows);
        var current = m.doc().flatMap(Pad.Doc::path).orElse(null);
        var name = m.root().getFileName() == null ? m.root().toString() : m.root().getFileName().toString();
        var header = ui.row(k.text(name.toUpperCase(Locale.ROOT), Type.XS).fontWeight(FontWeight.SEMI_BOLD)
                        .color(t.mutedForeground()).maxLines(1).grow(1))
                .align(Align.CENTER).height(t.space(9)).padding(Insets.symmetric(0, t.space(3)));
        var tree = ui.column(ui.each(rows, r -> r.path().toString(), r -> {
            var indent = ui.row().width(t.space(3.5f) * r.depth());
            var mark = k.text(r.folder() ? (m.expanded().contains(r.path()) ? "▾" : "▸") : "",
                    Type.XS).color(t.mutedForeground()).width(t.space(3.5f));
            var label = r.path().getFileName().toString();
            Msg press = r.folder() ? new Pad.Toggle(r.path()) : new Pad.Open(r.path());
            return k.sidebarItem(ui.row(indent, mark), label, "", r.path().equals(current), press);
        })).gap(t.space(0.25f)).padding(Insets.symmetric(t.space(1), t.space(2))).grow(1).scrollY();
        return ui.column(header, tree).width(240).background(t.muted().withAlpha(0.5));
    }

    private static void walk(Model m, Path folder, int depth, List<Row> out) {
        for (var e : m.listings().getOrDefault(folder, List.of())) {
            out.add(new Row(e.path(), e.folder(), depth));
            if (e.folder() && m.expanded().contains(e.path())) {
                walk(m, e.path(), depth + 1, out);
            }
        }
    }

    // ---- tabs ----------------------------------------------------------------------------------

    private static Node<Msg> tabs(Model m, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var indices = java.util.stream.IntStream.range(0, m.docs().size()).boxed().toList();
        var strip = ui.row(ui.each(indices, i -> m.docs().get(i).id(), i -> {
            var d = m.docs().get(i);
            boolean shown = i == m.active();
            var close = d.dirty()
                    ? ui.row(ui.spacer(), k.dot(t.space(2), t.foreground().withAlpha(0.6)), ui.spacer())
                            .align(Align.CENTER).size(t.space(5), t.space(5)).onPress(new Pad.Close(i))
                    : k.button("×", new Pad.Close(i), Kit.Variant.GHOST, Kit.Size.XS).width(t.space(5));
            return ui.row(k.text(d.name(), Type.SM).color(shown ? t.foreground() : t.mutedForeground()).maxLines(1),
                            close)
                    .gap(t.space(1.5f)).align(Align.CENTER).height(t.space(9))
                    .padding(Insets.of(0, t.space(1.5f), 0, t.space(3)))
                    .background(shown ? t.background() : t.muted().withAlpha(0.5))
                    .hover(Style.empty().background(shown ? t.background() : t.accent())).transition(Kit.COLORS)
                    .onPress(new Pad.Show(i));
        })).gap(1).background(t.border());
        return ui.column(ui.row(strip, ui.row().grow(1).height(t.space(9)).background(t.muted().withAlpha(0.5)))
                .background(t.border()), k.separator());
    }

    // ---- the bar above the editor ----------------------------------------------------------------

    private static Node<Msg> panel(Model m, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var bar = switch (m.panel()) {
            case NONE -> null;
            case FIND -> {
                int count = m.doc().map(d -> Search.all(d.text(), m.find(), 10_000).size()).orElse(0);
                var counted = m.find().isEmpty() ? "" : count == 0 ? "No matches"
                        : count >= 10_000 ? "10000+ matches" : count + (count == 1 ? " match" : " matches");
                yield ui.row(
                                k.input(m.find(), "Find", Pad.FindText::new, true).width(260),
                                k.input(m.replace(), "Replace with", Pad.ReplaceText::new).width(220),
                                k.button("Previous", new Pad.FindPrev(), Kit.Variant.OUTLINE, Kit.Size.SM),
                                k.button("Next", new Pad.FindNext(), Kit.Variant.SECONDARY, Kit.Size.SM),
                                k.button("Replace", new Pad.ReplaceOne(), Kit.Variant.OUTLINE, Kit.Size.SM),
                                k.button("All", new Pad.ReplaceAll(), Kit.Variant.OUTLINE, Kit.Size.SM),
                                k.text(counted, Type.XS).color(t.mutedForeground()),
                                ui.spacer(),
                                k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                        .gap(t.space(2)).align(Align.CENTER)
                        .onKey("enter", new Pad.FindNext()).onKey("shift-enter", new Pad.FindPrev());
            }
            case QUICK_OPEN -> {
                var hits = Search.files(m.root(), m.index(), m.query(), 12);
                var list = ui.column(ui.each(hits, Path::toString, p -> k.sidebarItem(
                        k.text(p.getFileName().toString(), Type.SM).fontWeight(FontWeight.MEDIUM),
                        m.root().relativize(p).toString(), "", false, new Pad.QuickPick(p)))).gap(t.space(0.25f));
                yield ui.column(
                                ui.row(k.input(m.query(), "Go to file…", Pad.Query::new, true).grow(1),
                                        k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                                        .gap(t.space(2)).align(Align.CENTER),
                                hits.isEmpty() ? k.muted(m.index().isEmpty() ? "Indexing…" : "No file matches")
                                        : list)
                        .gap(t.space(2)).onKey("enter", new Pad.QuickFirst());
            }
            case SAVE_AS -> ui.row(k.text("Save as", Type.SM).fontWeight(FontWeight.MEDIUM),
                            k.input(m.saveAs(), "path/to/file.txt", Pad.SaveAsPath::new, true).grow(1),
                            k.button("Save", new Pad.SaveAsConfirm(), Kit.Variant.PRIMARY, Kit.Size.SM),
                            k.button("Cancel", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                    .gap(t.space(2)).align(Align.CENTER).onKey("enter", new Pad.SaveAsConfirm());
        };
        if (bar == null) {
            return ui.column();
        }
        return ui.column(ui.column(bar).padding(Insets.symmetric(t.space(2), t.space(3))).background(t.card()),
                k.separator());
    }

    // ---- the editor ------------------------------------------------------------------------------

    private static Node<Msg> body(Model m, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        if (m.doc().isEmpty()) {
            return ui.column(ui.spacer(),
                            ui.row(ui.spacer(), ui.column(
                                    k.heading("Lotuspad", Type.XL),
                                    k.muted("A plain text editor, built with lotus-ui."),
                                    k.space(2),
                                    hint(k, "mod-n", "New file"),
                                    hint(k, "mod-p", "Open a file from the folder"),
                                    hint(k, "mod-b", "Show or hide the folder panel"),
                                    hint(k, "mod-f", "Find and replace")).gap(t.space(2)), ui.spacer()),
                            ui.spacer())
                    .grow(1);
        }
        var d = m.doc().get();
        var editor = ui.editor(d.text(), Pad.Edit::new).onCaret(Pad.Caret::new).autofocus(true).grow(1)
                .style(Style.empty().fontFamily(t.fonts().mono()).fontSize(13).lineHeight(1.6f).color(t.foreground()))
                .gutter(Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground()));
        if (m.panel() == Panel.FIND && !m.find().isEmpty()) {
            editor = editor.marks(Search.all(d.text(), m.find(), 2_000),
                    Style.empty().background(t.warning().withAlpha(0.25)));
        }
        if (m.found().isPresent()) {
            editor = editor.select(m.found().get(), m.token());
        }
        return ui.column(editor.key("doc-" + d.id())).grow(1);
    }

    private static Node<Msg> hint(Kit<Msg> k, String keystroke, String what) {
        var platform = lotus.api.Platform.current();
        return k.ui().row(k.kbd(lotus.api.Keystroke.parse(keystroke, platform).label(platform)).width(56),
                k.text(what, Type.SM)).gap(k.theme().space(3)).align(Align.CENTER);
    }

    // ---- status bar ------------------------------------------------------------------------------

    static final Map<String, String> LANGUAGES = Map.ofEntries(Map.entry("java", "Java"), Map.entry("kt", "Kotlin"),
            Map.entry("scala", "Scala"), Map.entry("js", "JavaScript"), Map.entry("mjs", "JavaScript"),
            Map.entry("ts", "TypeScript"), Map.entry("tsx", "TypeScript"), Map.entry("json", "JSON"),
            Map.entry("md", "Markdown"), Map.entry("py", "Python"), Map.entry("rs", "Rust"), Map.entry("go", "Go"),
            Map.entry("c", "C"), Map.entry("h", "C"), Map.entry("cpp", "C++"), Map.entry("swift", "Swift"),
            Map.entry("html", "HTML"), Map.entry("css", "CSS"), Map.entry("xml", "XML"), Map.entry("yml", "YAML"),
            Map.entry("yaml", "YAML"), Map.entry("toml", "TOML"), Map.entry("sh", "Shell"), Map.entry("sql", "SQL"),
            Map.entry("txt", "Plain Text"));

    static String language(Pad.Doc d) {
        var name = d.name();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "Plain Text" : LANGUAGES.getOrDefault(name.substring(dot + 1).toLowerCase(Locale.ROOT),
                name.substring(dot + 1).toUpperCase(Locale.ROOT));
    }

    private static Node<Msg> status(Model m, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var parts = new ArrayList<Node<Msg>>();
        if (!m.notice().isEmpty()) {
            parts.add(k.text(m.notice(), Type.XS).color(t.foreground()).maxLines(1).grow(1));
        } else {
            var where = m.doc().flatMap(Pad.Doc::path).map(p -> m.root().relativize(p.toAbsolutePath()).toString())
                    .orElse(m.doc().map(Pad.Doc::name).orElse(m.root().toString()));
            parts.add(k.text(where, Type.XS).color(t.mutedForeground()).maxLines(1).grow(1));
        }
        m.doc().ifPresent(d -> {
            var c = d.caret();
            var at = "Ln " + c.line() + ", Col " + c.column() + (c.selected() > 0 ? " (" + c.selected() + " selected)" : "");
            for (var label : new String[] {at, language(d), "UTF-8", d.eol().label()}) {
                parts.add(k.text(label, Type.XS).color(t.mutedForeground()));
            }
            if (d.dirty()) {
                parts.add(k.text("Edited", Type.XS).color(t.warning()));
            }
        });
        var keyed = new ArrayList<Node.Keyed<Msg>>();
        for (int i = 0; i < parts.size(); i++) {
            keyed.add(parts.get(i).key(i));
        }
        return ui.column(k.separator(), ui.row(keyed).gap(t.space(4)).align(Align.CENTER)
                .height(t.space(7)).padding(Insets.symmetric(0, t.space(3))).background(t.muted().withAlpha(0.5)));
    }
}
