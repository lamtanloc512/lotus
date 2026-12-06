package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Access;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Role;
import lotus.core.AccessAction;
import lotus.core.AccessNode;
import lotus.core.AccessTree;
import lotus.core.FocusTree;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Look;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The law of names: everything Lotuspad lets the user press or focus is a node a screen reader can find, with a role
 * and a name, on the README's screens and in every state below. A box that is not a control (a scrim that closes what
 * is over it) says so with {@link Role#NONE} and is no node.
 */
class NamedLawTest {

    private static final Size WINDOW = Size.of(1300, 800);

    private Path root;
    private final List<String> found = new ArrayList<>();

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("lotuspad-named").toRealPath();
        Files.createDirectories(root.resolve("src/inner"));
        Files.writeString(root.resolve("src/inner/C.java"), "class C {}\n");
        Files.writeString(root.resolve("A.java"), "public class A {\n    int f() { return 1; }\n}\n");
        Files.writeString(root.resolve("B.md"), "# B\n");
    }

    @AfterTry
    void clean() throws IOException {
        for (var dir : List.of(root)) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** The controls on {@code app}'s screen that a reader cannot name, as {@code role path bounds handlers} lines. */
    static List<String> unnamed(Headless<Model, Msg> app) {
        var tree = app.access();
        var placed = app.measured();
        var out = new ArrayList<String>();
        for (var node : tree.nodes()) {
            boolean control = node.actions().contains(AccessAction.CLICK) || node.actions().contains(AccessAction.FOCUS);
            if (control && (node.name().isBlank() || node.role() == Role.NONE)) {
                var what = FocusTree.find(placed, node.path()).map(t -> describe(t.box().content())).orElse("?");
                out.add(node.role() + " " + node.bounds() + " " + what);
            }
        }
        return out;
    }

    private static String describe(Node<Msg> node) {
        if (node instanceof Node.Box<Msg> b) {
            return b.handlers().stream().filter(h -> h instanceof Handler.OnPress<Msg> || h instanceof Handler.OnPressAt<Msg>)
                    .map(h -> h instanceof Handler.OnPress<Msg> p ? String.valueOf(p.message()) : "at").toList().toString();
        }
        return node.getClass().getSimpleName();
    }

    private void check(String state, Headless<Model, Msg> app) {
        unnamed(app).forEach(u -> found.add(state + ": " + u));
    }

    private void everyStateNamesItsControls() {
        assertThat(found.stream().distinct().toList()).isEmpty();
    }

    private Headless<Model, Msg> start() {
        return Headless.start(Lotuspad.program(root, Theme.light()), WINDOW, TextMeasurer.monospace(), Platform.MAC)
                .settle();
    }

    private Headless<Model, Msg> editor() {
        var app = start().send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        app.send(new Pad.Toggle(root.resolve("src"))).settle();
        app.doubleClick("A.java").settle().clickOn("B.md").settle();
        app.send(new Pad.Open(root.resolve("A.java"), true)).settle();
        return app;
    }

    @Example
    void theReadmeScreens() throws IOException {
        for (boolean dark : new boolean[] {false, true}) {
            var look = Look.modern(dark);
            var project = Showcase.project();
            try {
                var app = Showcase.agent(project, look.theme(), look, TextMeasurer.monospace());
                check(look.name() + ": the agent at work", app);
                Showcase.editor(app, project);
                check(look.name() + ": the editor on the changed file", app);
            } finally {
                try (var walk = Files.walk(project.getParent())) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        }
        everyStateNamesItsControls();
    }

    @Example
    void theEditorItsPanelsAndItsStatusBar() {
        var app = editor();
        check("editor, tabs, folder", app);
        app.send(new Harness.ToggleRight()).settle();
        check("editor, right panel", app);
        app.send(new Code.Event(new Lsp.Diagnostics(root.resolve("A.java"), List.of(new Lsp.Diagnostic(
                new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 4)), Lsp.Severity.ERROR, "broken", "x"))))).settle();
        app.send(new Code.Event(Lsp.Status.loading("java", "jdtls", "Building 98%"))).settle();
        check("status bar with a problem and a busy server", app);
        app.send(new GitPanel.Show(true)).settle();
        check("git page", app);
        app.send(new ProjectSearch.Show()).settle();
        check("search page", app);
        everyStateNamesItsControls();
    }

    @Example
    void theWelcomeScreen() {
        for (boolean dark : new boolean[] {false, true}) {
            var prefs = Prefs.DEFAULT.projects(List.of(root.resolve("src")));
            var app = Headless.start(Lotuspad.welcome(root, dark ? Theme.dark() : Theme.light(),
                    java.util.Optional.empty(), Pad.Env.quitting(() -> { }), PadView.Chrome.PLAIN, prefs,
                    UserKeys.NONE), WINDOW, TextMeasurer.monospace(), Platform.MAC).settle();
            check((dark ? "dark" : "light") + ": the welcome screen", app);
            assertThat(app.access().nodes()).anyMatch(n -> n.name().equals("Open src"));
        }
        everyStateNamesItsControls();
    }

    @Example
    void theAgentView() {
        check("agent view with the projects panel", start());
        everyStateNamesItsControls();
    }

    private static List<AccessNode> all(AccessTree tree, Role role) {
        return tree.nodes().stream().filter(n -> n.role() == role).toList();
    }

    private static List<AccessNode> under(AccessTree tree, AccessNode node) {
        return node.children().stream().map(id -> tree.node(id).orElseThrow()).toList();
    }

    @Example
    void aReaderWalksTheEditorAsItIsDrawn() {
        var app = editor();
        app.send(new Pad.Toggle(root.resolve("src/inner"))).settle();
        var tree = app.access();
        var folders = all(tree, Role.TREE);
        assertThat(folders).hasSize(1);
        var rows = under(tree, folders.getFirst());
        assertThat(rows).isNotEmpty().allMatch(r -> r.role() == Role.TREE_ITEM);
        var src = rows.stream().filter(r -> r.name().equals("src")).findFirst().orElseThrow();
        assertThat(src.access().level()).hasValue(1);
        assertThat(src.access().expanded()).hasValue(true);
        var inner = rows.stream().filter(r -> r.name().equals("inner")).findFirst().orElseThrow();
        assertThat(inner.access().level()).hasValue(2);
        var c = rows.stream().filter(r -> r.name().equals("C.java")).findFirst().orElseThrow();
        assertThat(c.access().level()).hasValue(3);
        assertThat(c.access().expanded()).isEmpty();
        assertThat(rows).allMatch(r -> r.setSize() == rows.size() && r.position() >= 1);

        var strips = all(tree, Role.TAB_LIST).stream().filter(n -> n.name().equals("Open files")).toList();
        assertThat(strips).hasSize(1);
        var tabs = under(tree, strips.getFirst());
        assertThat(tabs).extracting(AccessNode::name).contains("A.java", "B.md");
        assertThat(tabs).allMatch(n -> n.role() == Role.TAB);
        assertThat(tabs).filteredOn(n -> n.access().selected().orElse(false)).extracting(AccessNode::name)
                .containsExactly("A.java");

        assertThat(all(tree, Role.REGION)).extracting(AccessNode::name).contains("Status bar");
        assertThat(all(tree, Role.TOOLBAR)).extracting(AccessNode::name).contains("Activity bar");
        assertThat(all(tree, Role.TEXT_AREA)).extracting(AccessNode::name).contains("A.java");
    }

    @Example
    void aMenuIsAMenuAndADialogIsOneDialog() {
        var app = editor();
        app.send(new Menus.ShowMenu(new Menus.Text(), new lotus.api.Anchor(500, 300, 1300, 800))).settle();
        var tree = app.access();
        var menus = all(tree, Role.MENU);
        assertThat(menus).hasSize(1);
        assertThat(under(tree, menus.getFirst())).isNotEmpty()
                .allMatch(n -> n.role() == Role.MENU_ITEM || n.role() == Role.HEADING);
        assertThat(all(tree, Role.TREE)).as("the page under an open menu is hidden").isEmpty();
        assertThat(all(tree, Role.BUTTON)).as("the layer that closes the menu is no control").isEmpty();

        app.send(new Menus.CloseMenu()).send(new Settings.Show(Settings.Section.EDITOR)).settle();
        tree = app.access();
        var dialogs = all(tree, Role.DIALOG);
        assertThat(dialogs).hasSize(1);
        var switches = all(tree, Role.SWITCH);
        assertThat(switches).isNotEmpty().allMatch(n -> !n.name().isBlank() && n.access().checked().isPresent());
        assertThat(all(tree, Role.RADIO)).allMatch(n -> n.access().checked().isPresent());
    }

    @Example
    void barsMenusAndDialogs() {
        var app = editor();
        app.send(new Pad.FindShow()).settle();
        check("find bar", app);
        app.send(new Pad.PanelClose()).send(new Pad.QuickShow()).settle();
        check("quick open", app);
        app.send(new Pad.PanelClose()).send(new Menus.ShowMenu(new Menus.Text(), new lotus.api.Anchor(500, 300, 1300, 800)))
                .settle();
        check("text menu", app);
        app.send(new Menus.CloseMenu()).send(new Palette.Show()).settle();
        check("palette", app);
        app.send(new Palette.Close()).send(new Settings.Show(Settings.Section.MODEL)).settle();
        check("settings", app);
        app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle();
        check("settings, appearance", app);
        app.send(new Settings.Show(Settings.Section.EDITOR)).settle();
        check("settings, editor", app);
        everyStateNamesItsControls();
    }
}
