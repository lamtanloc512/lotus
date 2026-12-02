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
import lotus.api.TextRange;
import lotus.api.Ui;
import lotus.kit.Icons;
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

    /** How the window's top is drawn. */
    enum Chrome {
        /** Under the system's title bar. */
        PLAIN,
        /** In place of the macOS title bar: room on the left for the window buttons. */
        MAC
    }

    static Node<Msg> view(Model m, Ui<Msg> ui, Theme t) {
        return view(m, ui, t, Chrome.PLAIN);
    }

    static Node<Msg> view(Model m, Ui<Msg> ui, Theme system, Chrome chrome) {
        var t = m.prefs().theme(system); // the system's look unless the user chose light or dark
        var k = new Kit<>(ui, t);
        boolean agent = m.harness().view() == Harness.View.AGENT;
        var main = agent ? HarnessView.main(m, k) : ui.column(panel(m, k), body(m, k), status(m, k)).grow(1);
        // the shell: the grey window holds the title bar and the sidebar; the content is a rounded panel in it
        var content = ui.column(main).grow(1).radius(t.radiusXl()).border(1, t.border()).background(t.background())
                .shadow(k.shadowXs()).clip();
        if (m.harness().layout().right()) { // the right-hand panel: the conversation beside code, or the session's facts
            var panel = (agent ? HarnessView.right(m, k) : HarnessView.beside(m, k)).width(m.prefs().panel())
                    .radius(t.radiusXl()).border(1, t.border()).background(t.background()).shadow(k.shadowXs()).clip();
            var splitter = ui.row().width(Pad.SPLITTER).onDrag(lotus.api.Axis.ROW, Harness.ResizeRight::new);
            content = ui.row(content, splitter, panel).grow(1);
        }
        Node.Box<Msg> below;
        if (m.sidebar()) {
            var side = agent ? HarnessView.sidebar(m, k) : sidebar(m, k);
            var splitter = ui.row().width(Pad.SPLITTER).onDrag(lotus.api.Axis.ROW, Pad.ResizeSidebar::new);
            below = ui.row(side, splitter, content).padding(Insets.of(0, t.space(2), t.space(2), 0));
        } else {
            below = ui.row(content).padding(Insets.of(0, t.space(2), t.space(2), t.space(2)));
        }
        var root = ui.column(toolbar(m, k, chrome), below.grow(1));
        root = root.background(shell(t));
        var layers = new ArrayList<Node<Msg>>();
        layers.add(root);
        m.harness().dialog().ifPresent(d -> layers.add(HarnessView.dialog(m, d, k, t)));
        Code.layer(m, k).ifPresent(layers::add);
        Toasts.layer(m, k).ifPresent(layers::add);
        Menus.layer(m, k).ifPresent(layers::add);
        Palette.layer(m, k).ifPresent(layers::add);
        // always a stack, even of one layer: the page keeps its place in the tree when a menu or popup opens
        // over it, so its editors keep their carets and undo
        return keys(stacked(layers), m);
    }

    /** The app's shortcuts, on the window's root so they work with nothing focused. */
    private static Node.Box<Msg> keys(Node.Box<Msg> box, Model m) {
        for (var k : PadCommands.REGISTRY.keys(PadCommands.KEYS, Keymap.Context.APP, m)) {
            box = box.onKey(k.keystroke(), k.message());
        }
        return box;
    }

    /** The window's own colour, around the content panel. */
    static lotus.api.Color shell(Theme t) {
        return t.muted();
    }

    /** {@code layers} stacked, the first at the bottom. */
    private static Node.Box<Msg> stacked(List<Node<Msg>> layers) {
        var keyed = new ArrayList<Node.Keyed<Msg>>();
        for (int i = 0; i < layers.size(); i++) {
            keyed.add(layers.get(i).key("layer-" + i));
        }
        return new Node.Box<>(lotus.api.Axis.STACK, List.copyOf(keyed), Style.empty(), List.of());
    }

    // ---- folder panel ----------------------------------------------------------------------------

    record Row(Path path, boolean folder, int depth) {
    }

    private static Node<Msg> sidebar(Model m, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var rows = new ArrayList<Row>();
        walk(m, m.root(), 0, rows);
        var current = m.tab().flatMap(Pad.Tab::path).orElse(null);
        var name = m.root().getFileName() == null ? m.root().toString() : m.root().getFileName().toString();
        var header = ui.row(k.text(name.toUpperCase(Locale.ROOT), Type.XS).fontWeight(FontWeight.SEMI_BOLD)
                        .color(t.mutedForeground()).maxLines(1).grow(1))
                .align(Align.CENTER).height(t.space(9)).padding(Insets.symmetric(0, t.space(3)));
        var tree = ui.column(ui.each(rows, r -> r.path().toString(), r -> {
            // one guide per level: a hairline under the chevron of each folder this row is in, as VS Code draws
            var guides = new ArrayList<Node.Keyed<Msg>>();
            for (int level = 0; level < r.depth(); level++) {
                guides.add(ui.row(ui.row().width(1).height(k.metrics(Kit.Size.DEFAULT).height()).background(t.border()))
                        .width(t.space(3.5f)).padding(Insets.of(0, 0, 0, 7)).key(level));
            }
            var indent = ui.row(guides);
            boolean open = m.expanded().contains(r.path());
            Node<Msg> mark = r.folder() ? k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 14)
                    : ui.row().width(14);
            var label = r.path().getFileName().toString();
            var kind = r.folder() ? k.icon(open ? Icons.FOLDER_OPEN : Icons.FOLDER, 15)
                    : fileGlyph(k, label, 15);
            // one click shows a file in the preview tab; a double click keeps it open
            Msg press = r.folder() ? new Pad.Toggle(r.path()) : new Pad.Open(r.path(), false);
            Menus.Target target = r.folder() ? new Menus.Folder(r.path()) : new Menus.File(r.path());
            var item = tinted(k.sidebarItem(ui.row(indent, mark, kind).gap(t.space(1.5f)).align(Align.CENTER), label, "",
                    r.path().equals(current), press), Changes.tint(m.projects().changes(), r.path(), r.folder()), t)
                    .onContextMenu(a -> new Menus.ShowMenu(target, a));
            return r.folder() ? item : item.onDoublePress(new Pad.Open(r.path(), true));
        })).padding(Insets.symmetric(t.space(1), t.space(2))).grow(1).scrollY(); // no gap: the guides run on
        return ui.column(header, tree).width(m.prefs().sidebar())
                .onContextMenu(a -> new Menus.ShowMenu(new Menus.Folder(m.root()), a));
    }

    /** {@code item} with its name in the colour git's {@code tint} has in the theme; unchanged when there is none. */
    private static Node.Box<Msg> tinted(Node.Box<Msg> item, java.util.Optional<lotus.git.Git.Tint> tint, Theme t) {
        if (tint.isEmpty()) {
            return item;
        }
        var children = new ArrayList<Node<Msg>>();
        boolean named = false;
        for (var c : item.children()) {
            if (!named && c instanceof Node.Text<Msg> name) { // the first text is the name; the icons are boxes
                children.add(name.style(Style.empty().color(Changes.color(tint.get(), t))));
                named = true;
            } else {
                children.add(c);
            }
        }
        return new Node.Box<>(item.axis(), children, item.style(), item.handlers());
    }

    /** The icon of the file {@code name} in a box {@code side} wide, in its kind's colour. */
    static Node.Graphic<Msg> fileGlyph(Kit<Msg> k, String name, float side) {
        var kind = fileKind(name);
        var icon = k.icon(kind.icon(), side);
        return kind.tint().map(icon::color).orElse(icon);
    }

    /**
     * A file's kind as the panel and the tabs show it: an icon and the colour editors give it.
     *
     * @param icon the icon
     * @param tint its colour; none: the muted text colour
     */
    record FileKind(lotus.api.Icon icon, java.util.Optional<lotus.api.Color> tint) {
    }

    private static FileKind seti(lotus.api.Icon icon, int rgb) {
        return new FileKind(icon, java.util.Optional.of(lotus.api.Color.rgb((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255)));
    }

    private static final int RED = 0xCC3E44, BLUE = 0x519ABA, YELLOW = 0xCBCB41, ORANGE = 0xE37933, GREEN = 0x8DC149,
            PURPLE = 0xA074C4, PINK = 0xF55385, GREY = 0x6D8086;

    /** The icon and colour of the file {@code name}, by its name and extension; a plain file icon when unknown. */
    static FileKind fileKind(String name) {
        var lower = name.toLowerCase(Locale.ROOT);
        var ext = lower.contains(".") ? lower.substring(lower.lastIndexOf('.') + 1) : "";
        var known = switch (lower) {
            case "pom.xml" -> seti(lotus.kit.FileIcons.MAVEN, RED);
            case "dockerfile" -> seti(lotus.kit.FileIcons.DOCKER, BLUE);
            case ".gitignore", ".gitattributes", ".gitmodules" -> seti(lotus.kit.FileIcons.GIT, ORANGE);
            case "license", "license.md", "license.txt", "notice" -> seti(lotus.kit.FileIcons.LICENSE, YELLOW);
            default -> switch (ext) {
                case "java" -> seti(Icons.COFFEE, 0xE0574F); // a cup, as Zed shows Java; Seti's is a letter J
                case "py", "pyi" -> seti(lotus.kit.FileIcons.PYTHON, BLUE);
                case "js", "mjs", "cjs" -> seti(lotus.kit.FileIcons.JAVASCRIPT, YELLOW);
                case "ts" -> seti(lotus.kit.FileIcons.TYPESCRIPT, BLUE);
                case "jsx", "tsx" -> seti(lotus.kit.FileIcons.REACT, BLUE);
                case "json", "jsonc" -> seti(lotus.kit.FileIcons.JSON, YELLOW);
                case "md", "markdown" -> seti(lotus.kit.FileIcons.MARKDOWN, BLUE);
                case "html", "htm" -> seti(lotus.kit.FileIcons.HTML, ORANGE);
                case "css" -> seti(lotus.kit.FileIcons.CSS, BLUE);
                case "scss", "sass" -> seti(lotus.kit.FileIcons.SASS, PINK);
                case "xml" -> seti(lotus.kit.FileIcons.XML, ORANGE);
                case "yml", "yaml" -> seti(lotus.kit.FileIcons.YML, PURPLE);
                case "rs" -> seti(lotus.kit.FileIcons.RUST, GREY);
                case "go" -> seti(lotus.kit.FileIcons.GO, BLUE);
                case "c", "h" -> seti(lotus.kit.FileIcons.C, BLUE);
                case "cpp", "cc", "cxx", "hpp" -> seti(lotus.kit.FileIcons.CPP, BLUE);
                case "swift" -> seti(lotus.kit.FileIcons.SWIFT, ORANGE);
                case "scala" -> seti(lotus.kit.FileIcons.SCALA, RED);
                case "rb" -> seti(lotus.kit.FileIcons.RUBY, RED);
                case "php" -> seti(lotus.kit.FileIcons.PHP, PURPLE);
                case "lua" -> seti(lotus.kit.FileIcons.LUA, BLUE);
                case "sh", "bash", "zsh" -> seti(lotus.kit.FileIcons.SHELL, GREEN);
                case "toml", "ini", "conf", "properties", "editorconfig" -> seti(lotus.kit.FileIcons.CONFIG, GREY);
                case "csv" -> seti(lotus.kit.FileIcons.CSV, GREEN);
                case "pdf" -> seti(lotus.kit.FileIcons.PDF, RED);
                case "ttf", "otf", "woff", "woff2" -> seti(lotus.kit.FileIcons.FONT, RED);
                case "svg" -> seti(lotus.kit.FileIcons.SVG, PURPLE);
                case "png", "jpg", "jpeg", "gif", "webp", "ico", "icns", "bmp" -> seti(lotus.kit.FileIcons.IMAGE, PURPLE);
                default -> null;
            };
        };
        return known != null ? known : new FileKind(fileIcon(name), java.util.Optional.empty());
    }

    /** The line icon for a file, by its language: what {@link #fileKind} falls back to. */
    static lotus.api.Icon fileIcon(String name) {
        var lower = name.toLowerCase(Locale.ROOT);
        if (lower.matches(".*\\.(png|jpe?g|gif|svg|webp|ico|icns|bmp)$")) {
            return Icons.FILE_IMAGE;
        }
        return switch (Languages.of(name).lexer()) {
            case "c", "hash" -> Icons.FILE_CODE;
            case "json" -> Icons.FILE_BRACES;
            case "md", "xml" -> Icons.FILE_TEXT;
            default -> lower.endsWith(".txt") || lower.endsWith(".log") ? Icons.FILE_TEXT : Icons.FILE;
        };
    }

    private static void walk(Model m, Path folder, int depth, List<Row> out) {
        for (var e : m.listings().getOrDefault(folder, List.of())) {
            out.add(new Row(e.path(), e.folder(), depth));
            if (e.folder() && m.expanded().contains(e.path())) {
                walk(m, e.path(), depth + 1, out);
            }
        }
    }

    // ---- the title bar: buttons and tabs ----------------------------------------------------------

    /** The bar at the top: window buttons' room, panel, quick open and folder buttons, tabs as pills, new tab. */
    private static Node<Msg> toolbar(Model m, Kit<Msg> k, Chrome chrome) {
        var ui = k.ui();
        var t = k.theme();
        var indices = java.util.stream.IntStream.range(0, m.docs().size()).boxed().toList();
        var tabs = ui.row(ui.each(indices, i -> m.docs().get(i).id(), i -> {
            var d = m.docs().get(i);
            boolean shown = i == m.active();
            Node<Msg> close = d.pinned() ? k.slot(k.icon(Icons.PIN, k.metrics(Kit.Size.XS).icon()).color(t.mutedForeground()))
                    : d.dirty()
                    ? k.slot(k.tabDot(t.foreground().withAlpha(0.6))).onPress(new Pad.Close(i))
                    : k.iconButton(Icons.X, new Pad.Close(i), Kit.Size.XS);
            // the preview tab, in italics: the next file opened with one click takes its place
            return k.tab(fileKind(d.name()).tint().map(c -> k.tabIcon(fileKind(d.name()).icon(), shown).color(c))
                    .orElse(k.tabIcon(fileIcon(d.name()), shown)), d.name(), shown, d.preview(), close, new Pad.Show(i))
                    .onDoublePress(new Pad.Keep(i))
                    .onContextMenu(a -> new Menus.ShowMenu(new Menus.Tab(i), a));
        })).gap(t.space(1)).align(Align.CENTER);
        // room for the window buttons the system draws over a bar that replaces its title bar
        var buttons = ui.row().width(chrome == Chrome.MAC ? lotus.desktop.WindowOptions.Titlebar.INSET : 0);
        var left = ui.row(buttons, k.iconButton(Icons.PANEL_LEFT, new Pad.ToggleSidebar(), Kit.Size.SM),
                k.iconButton(Icons.SEARCH, new Pad.QuickShow(), Kit.Size.SM),
                k.iconButton(Icons.FOLDER_OPEN, new Pad.OpenFolder(), Kit.Size.SM),
                k.iconButton(Icons.SETTINGS, new Settings.Show(Settings.Section.MODEL), Kit.Size.SM));
        boolean agent = m.harness().view() == Harness.View.AGENT;
        var views = k.segmented(k.segment("Agent", agent, new Harness.ShowView(Harness.View.AGENT)),
                k.segment("Editor", !agent, new Harness.ShowView(Harness.View.EDITOR)));
        Node<Msg> middle = agent ? sessionTabs(m, k) : tabs;
        var right = k.iconButton(Icons.PANEL_RIGHT, new Harness.ToggleRight(), Kit.Size.SM);
        var row = ui.row(left.gap(t.space(0.5f)).align(Align.CENTER), ui.row().width(t.space(2)), views,
                        ui.row().width(t.space(2)), middle,
                        k.iconButton(Icons.PLUS, agent ? new Harness.NewSession() : new Pad.NewDoc(), Kit.Size.SM),
                        agent ? k.iconMenuButton(Icons.HISTORY, at -> new Menus.ShowMenu(new Menus.History(), at),
                                Kit.Size.SM) : ui.row(),
                        ui.spacer(), m.harness().layout().right() ? right.background(t.accent()) : right,
                        ui.row().width(t.space(1)))
                .gap(t.space(1)).align(Align.CENTER).height(lotus.desktop.WindowOptions.Titlebar.HEIGHT)
                .padding(Insets.symmetric(0, t.space(chrome == Chrome.MAC ? 0 : 2)));
        return row.dragWindow();
    }

    /** The sessions open as tabs: a pill each, the shown one raised, with a close button. */
    private static Node<Msg> sessionTabs(Model m, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var h = m.harness();
        var pills = new ArrayList<Node.Keyed<Msg>>();
        for (var id : h.layout().tabs()) {
            int index = -1;
            for (int i = 0; i < h.sessions().size(); i++) {
                if (h.sessions().get(i).id().equals(id)) {
                    index = i;
                }
            }
            if (index < 0) {
                continue;
            }
            var s = h.sessions().get(index);
            boolean shown = index == h.current();
            Node<Msg> lead = switch (s.phase()) {
                case RUNNING -> k.tabDot(t.info());
                case ASKING -> k.tabDot(t.warning());
                case IDLE -> k.tabIcon(Icons.SPARKLES, shown);
            };
            var title = s.title().length() > 28 ? s.title().substring(0, 27) + "…" : s.title();
            var pill = k.tab(lead, title, shown, false, k.iconButton(Icons.X, new Harness.CloseTab(id), Kit.Size.XS),
                            new Harness.PickSession(index))
                    .onContextMenu(a -> new Menus.ShowMenu(new Menus.Session(h.sessions().indexOf(s)), a));
            pills.add(pill.key(id));
        }
        return ui.row(pills).gap(t.space(1)).align(Align.CENTER);
    }

    // ---- the bar above the editor ----------------------------------------------------------------

    private static Node<Msg> panel(Model m, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var bar = switch (m.panel()) {
            case NONE -> null;
            case FIND -> m.textless() ? null : FindBar.view(m, k);
            case GO_TO_LINE -> {
                if (m.textless()) {
                    yield null;
                }
                var typed = m.query();
                var at = m.doc().flatMap(d -> GoToLine.target(typed, d.text()));
                var hint = typed.isBlank() ? "Line or line:column" : at.isEmpty() ? "Not a line"
                        : "Line " + at.get().line() + ", column " + at.get().column();
                yield ui.row(
                                k.input(typed, "Line or line:column", Pad.GoToLineText::new, true, Kit.Size.SM).width(220),
                                k.text(hint, Type.XS).color(t.mutedForeground()),
                                ui.spacer(),
                                k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                        .gap(t.space(2)).align(Align.CENTER).onKey("enter", new Pad.GoToLineConfirm());
            }
            case QUICK_OPEN -> {
                var hits = Search.files(m.root(), m.index(), m.query(), 12);
                var list = ui.column(ui.each(hits, Path::toString, p -> k.sidebarItem(
                        k.text(p.getFileName().toString(), Type.SM).fontWeight(FontWeight.MEDIUM),
                        m.root().relativize(p).toString(), "", false, new Pad.QuickPick(p)))).gap(t.space(0.25f));
                yield ui.column(
                                ui.row(k.input(m.query(), "Go to file…", Pad.Query::new, true, Kit.Size.SM).grow(1),
                                        k.button("×", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                                        .gap(t.space(2)).align(Align.CENTER),
                                hits.isEmpty() ? k.muted(m.index().isEmpty() ? "Indexing…" : "No file matches")
                                        : list)
                        .gap(t.space(2)).onKey("enter", new Pad.QuickFirst());
            }
            case PROBLEMS -> Code.problems(m, k);
            case REFERENCES -> Code.references(m, k);
            case RENAME_SYMBOL -> Code.renameBar(m, k);
            case SYMBOLS -> Symbols.bar(m, k);
            case NEW_FILE, NEW_FOLDER, RENAME -> {
                var target = m.nameFor().map(p -> m.root().relativize(p).toString()).orElse("");
                var what = switch (m.panel()) {
                    case NEW_FILE -> "New file in " + (target.isEmpty() ? "the folder" : target);
                    case NEW_FOLDER -> "New folder in " + (target.isEmpty() ? "the folder" : target);
                    default -> "Rename " + target + " to";
                };
                var go = m.panel() == Panel.RENAME ? "Rename" : "Create";
                yield ui.row(k.text(what, Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1),
                                k.input(m.saveAs(), "name", Menus.NameText::new, true, Kit.Size.SM).grow(1),
                                k.button(go, new Menus.NameConfirm(), Kit.Variant.PRIMARY, Kit.Size.SM),
                                k.button("Cancel", new Pad.PanelClose(), Kit.Variant.GHOST, Kit.Size.SM))
                        .gap(t.space(2)).align(Align.CENTER).onKey("enter", new Menus.NameConfirm());
            }
            case SAVE_AS -> ui.row(k.text("Save as", Type.SM).fontWeight(FontWeight.MEDIUM),
                            k.input(m.saveAs(), "path/to/file.txt", Pad.SaveAsPath::new, true, Kit.Size.SM).grow(1),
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
        return m.tab().map(tab -> switch (tab) {
            case Pad.Doc d -> editor(m, d, k);
            case Pad.Picture p -> picture(p, k);
            case Pad.Other o -> other(o, k);
        }).orElseGet(() -> empty(k));
    }

    /**
     * A picture fitted in the tab when larger, at its own size when smaller, in the middle, over a grey midway
     * between the theme's page and text, so transparent parts of dark and light pictures both read.
     */
    private static Node<Msg> picture(Pad.Picture p, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var picture = ui.picture(p.image()).fit(Node.Picture.Fit.SCALE_DOWN).grow(1)
                .background(t.mutedForeground().withAlpha(0.4));
        return ui.column(picture.key("picture-" + p.id())).padding(t.space(6)).grow(1)
                .onContextMenu(a -> new Menus.ShowMenu(new Menus.File(p.file()), a));
    }

    /** A file Lotuspad cannot show: what it is, and the two places that can show it. */
    private static Node<Msg> other(Pad.Other o, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var finder = lotus.api.Platform.current() == lotus.api.Platform.MAC ? "Reveal in Finder" : "Show in Folder";
        var card = ui.column(
                        ui.row(ui.spacer(), k.icon(Icons.FILE, 40).color(t.mutedForeground()), ui.spacer()),
                        ui.row(ui.spacer(), k.heading(o.name(), Type.LG).maxLines(2), ui.spacer()),
                        ui.row(ui.spacer(), k.muted(o.why()), ui.spacer()),
                        ui.row(ui.spacer(), k.text(size(o.size()), Type.SM).color(t.mutedForeground()), ui.spacer()),
                        k.space(2),
                        ui.row(ui.spacer(),
                                k.button("Open with Default App", new Menus.OpenDefault(o.file()), Kit.Variant.PRIMARY,
                                        Kit.Size.SM),
                                k.button(finder, new Menus.Reveal(o.file()), Kit.Variant.OUTLINE, Kit.Size.SM),
                                ui.spacer()).gap(t.space(2)))
                .gap(t.space(2)).maxWidth(t.space(140));
        return ui.column(ui.spacer(), ui.row(ui.spacer(), card.key("other-" + o.id()), ui.spacer()), ui.spacer())
                .padding(t.space(6)).grow(1);
    }

    /** A file's size as people read it: {@code 812 bytes}, {@code 4.2 KB}, {@code 2.4 MB}. */
    static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + (bytes == 1 ? " byte" : " bytes");
        }
        var units = new String[] {"KB", "MB", "GB", "TB"};
        double value = bytes;
        int unit = -1;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(Locale.ROOT, value < 10 ? "%.1f %s" : "%.0f %s", value, units[unit]);
    }

    private static Node<Msg> empty(Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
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

    private static Node<Msg> editor(Model m, Pad.Doc d, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var syntax = m.syntax().orElseGet(() -> lotus.kit.SyntaxTheme.of(t));
        var ink = syntax.foreground().orElse(t.foreground());
        var editorStyle = Style.empty().fontFamily(t.fonts().mono()).fontSize(m.prefs().codeSize()).lineHeight(1.6f)
                .color(ink);
        var gutter = Style.empty().background(t.muted().withAlpha(0.5)).color(t.mutedForeground());
        if (syntax.background().isPresent()) { // an imported theme brings its own page
            var page = syntax.background().get();
            editorStyle = editorStyle.background(page);
            gutter = gutter.background(page).color(ink.withAlpha(0.45));
        }
        var indent = d.indent().opens(Languages.of(d.name()).opens());
        if (m.prefs().guides()) {
            indent = indent.guides(syntax.guides().orElse(syntax.background().isPresent() ? ink.withAlpha(0.15) : t.border()));
        }
        var editor = ui.editor(d.text(), Pad.Edit::new).onCaret(Pad.Caret::new).autofocus(true).grow(1)
                .style(editorStyle).gutter(gutter).lineNumbers(m.prefs().lineNumbers())
                .highlight(Languages.highlighter(Languages.of(d.name()), syntax))
                .indent(indent).syntax(Languages.of(d.name()).syntax(m.prefs().autoClose()))
                .matchStyle(Style.empty().background(
                        syntax.background().isPresent() ? ink.withAlpha(0.22) : t.primary().withAlpha(0.28)));
        if (m.panel() == Panel.FIND) { // Find's marks win while its panel is open: no other uses then
            if (!m.find().isEmpty()) {
                editor = editor.marks(
                        Search.all(d.text(), m.find(), 2_000).fold(hits -> hits, err -> List.<TextRange>of()),
                        Style.empty().background(t.warning().withAlpha(0.25)));
            }
        } else if (!Code.highlightMarks(m, d).isEmpty()) { // the other uses of the symbol at the caret, quieter
            editor = editor.marks(Code.highlightMarks(m, d), Style.empty().background(t.muted()));
        }
        if (m.found().isPresent()) {
            editor = editor.select(m.found().get(), m.token());
        }
        editor = Code.decorate(editor, m, d, t).minimap(true).gutterMarks(Changes.bars(m.projects().changes(), d, t));
        return ui.column(editor.key("doc-" + d.id())).grow(1)
                .onContextMenu(a -> new Menus.ShowMenu(new Menus.Text(), a));
    }

    private static Node<Msg> hint(Kit<Msg> k, String keystroke, String what) {
        var platform = lotus.api.Platform.current();
        return k.ui().row(k.kbd(lotus.api.Keystroke.parse(keystroke, platform).label(platform)).width(56),
                k.text(what, Type.SM)).gap(k.theme().space(3)).align(Align.CENTER);
    }

    // ---- status bar ------------------------------------------------------------------------------

    static String language(Pad.Doc d) {
        return Languages.of(d.name()).name();
    }

    /**
     * What the status bar gives up when the editor is narrow, first to last: the directories of the file's
     * path (cut at their start, so the end stays), the language server's text, the encoding, the line ends, the
     * language, the indent, the file's name (cut at its start too), "Edited". The caret and the problem counts
     * stay whole.
     */
    private static final int PATH = 9, SERVER = 8, ENCODING = 7, ENDS = 6, LANGUAGE = 5, INDENT = 4, NAME = 3, EDITED = 2;

    private static Node<Msg> status(Model m, Kit<Msg> k) {
        var ui = k.ui();
        var t = k.theme();
        var parts = new ArrayList<Node<Msg>>();
        if (!m.notice().isEmpty()) {
            parts.add(item(k, k.text(m.notice(), Type.XS).color(t.foreground()).maxLines(1), PATH));
        } else {
            var where = m.tab().flatMap(Pad.Tab::path).map(p -> m.root().relativize(p.toAbsolutePath()).toString())
                    .orElse(m.tab().map(Pad.Tab::name).orElse(m.root().toString()));
            int slash = where.lastIndexOf('/') + 1; // the folder, then the name: only the folder gives way first
            if (slash > 0) {
                parts.add(ui.row(k.text(where.substring(0, slash), Type.XS).color(t.mutedForeground()).keepEnd())
                        .padding(Insets.of(0, 0, 0, t.space(2))).giveUp(PATH).clip());
            }
            var name = fact(k, where.substring(slash), t.mutedForeground(), NAME, true);
            parts.add(slash > 0 ? name.padding(Insets.of(0, t.space(2), 0, 0)) : name);
        }
        parts.add(ui.spacer());
        m.tab().ifPresent(tab -> {
            switch (tab) {
                case Pad.Doc d -> textFacts(m, d, k, parts);
                case Pad.Picture p -> {
                    var image = p.image();
                    parts.add(fact(k, image.width() + " \u00d7 " + image.height() + " pixels", t.mutedForeground(), 0, false));
                    parts.add(fact(k, image.format().label(), t.mutedForeground(), ENCODING, false));
                    parts.add(fact(k, size(p.size()), t.mutedForeground(), ENDS, false));
                }
                case Pad.Other o -> parts.add(fact(k, size(o.size()), t.mutedForeground(), 0, false));
            }
        });
        var keyed = new ArrayList<Node.Keyed<Msg>>();
        for (int i = 0; i < parts.size(); i++) {
            keyed.add(parts.get(i).key(i));
        }
        return ui.column(k.separator(), ui.row(keyed).align(Align.CENTER)
                .height(t.space(7)).padding(Insets.of(0, t.space(1), 0, t.space(1))).background(t.muted().withAlpha(0.5)));
    }

    /** A status item: its side padding makes the gaps, so an item that gives up takes its gap with it. */
    private static Node.Box<Msg> item(Kit<Msg> k, Node<Msg> content, int rank) {
        var box = k.ui().row(content).align(Align.CENTER).padding(Insets.symmetric(0, k.theme().space(2)));
        return rank > 0 ? box.giveUp(rank).clip() : box;
    }

    /** One fact on one line, which keeps its end if it is the file's name and is cut. */
    private static Node.Box<Msg> fact(Kit<Msg> k, String label, lotus.api.Color tone, int rank, boolean name) {
        var text = k.text(label, Type.XS).color(tone);
        return item(k, name ? text.keepEnd() : text.noWrap(), rank);
    }

    /** What the status bar says of a text document: caret, language, encoding, line ends, indent, edits, code. */
    private static void textFacts(Model m, Pad.Doc d, Kit<Msg> k, List<Node<Msg>> parts) {
        var t = k.theme();
        var c = d.caret();
        var at = "Ln " + c.line() + ", Col " + c.column() + (c.selected() > 0 ? " (" + c.selected() + " selected)" : "");
        var server = Code.serverState(m, d);
        parts.add(fact(k, at, t.mutedForeground(), 0, false));
        parts.add(fact(k, language(d), t.mutedForeground(), LANGUAGE, false));
        parts.add(fact(k, "UTF-8", t.mutedForeground(), ENCODING, false));
        parts.add(fact(k, d.eol().label(), t.mutedForeground(), ENDS, false));
        parts.add(item(k, k.text(d.indent().label(), Type.XS).color(t.mutedForeground()).noWrap(), INDENT)
                .onPress(new Pad.CycleIndent()));
        if (d.dirty()) {
            parts.add(fact(k, "Edited", t.warning(), EDITED, false));
        }
        parts.add(item(k, Code.problemCounts(m, k), 0));
        if (!server.isEmpty()) {
            parts.add(item(k, k.text(server, Type.XS).color(t.mutedForeground()).maxLines(1), SERVER));
        }
    }
}
