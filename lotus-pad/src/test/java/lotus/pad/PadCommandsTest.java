package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lotus.api.Handler;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Lotuspad's commands, key map and menu bar: no problems, and the same menus and root keys as before them. */
class PadCommandsTest {

    private static final List<Platform> PLATFORMS = List.of(Platform.MAC, Platform.WINDOWS, Platform.LINUX);

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("lotuspad-commands");
        Files.writeString(root.resolve("notes.txt"), "alpha\nbeta\n");
        Files.writeString(root.resolve("todo.txt"), "gamma\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Model, Msg> agent() {
        return Headless.start(Lotuspad.program(root, Theme.light()), Size.of(1200, 800), TextMeasurer.monospace(),
                Platform.MAC).settle();
    }

    private Headless<Model, Msg> editor() {
        return agent().send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private Headless<Model, Msg> editorWithFile() {
        return editor().doubleClick("notes.txt").settle().doubleClick("todo.txt").settle();
    }

    @Example
    void theRegistryKeyMapAndMenuBarHaveNoProblemsOnAnyPlatform() {
        for (var p : Platform.values()) {
            assertThat(PadCommands.REGISTRY.problems(PadCommands.KEYS, PadCommands.MENU_BAR, p)).as("%s", p).isEmpty();
        }
    }

    @Example
    void theCommandPaletteHasItsOwnKeyOnEveryPlatformAndIsInTheViewMenu() {
        var id = Palette.ID;
        assertThat(PadCommands.REGISTRY.find(id)).isPresent().get().extracting(Command::category).isEqualTo("View");
        assertThat(PadCommands.KEYS.first(Keymap.Context.APP, id).map(Keymap.Keys::toString)).contains("mod-shift-p");
        assertThat(PadCommands.KEYS.bindings().stream().filter(b -> b.keys().equals(Keymap.Keys.parse("mod-shift-p")))
                .map(Keymap.Bind::command)).containsExactly(id);
        for (var p : PLATFORMS) {
            assertThat(PadCommands.KEYS.conflicts(p)).as("%s", p).isEmpty();
        }
        assertThat(PadCommands.MENU_BAR.menus().stream().filter(m -> m.title().equals("View")).findFirst().orElseThrow()
                .items()).contains(MenuBar.item("view.command-palette"));
    }

    @Example
    void theMenuBarIsTheOneWrittenByHandBefore() {
        var old = List.of(
                lotus.api.Menu.of("Agent", lotus.api.Menu.item("New Session", "mod-n"), lotus.api.Menu.item("Stop", "mod-period"),
                        lotus.api.Menu.separator(), lotus.api.Menu.item("Show Agent", "mod-shift-a"),
                        lotus.api.Menu.item("Show Editor", "mod-shift-e")),
                lotus.api.Menu.of("File", lotus.api.Menu.item("New (Session or File)", "mod-n"),
                        lotus.api.Menu.item("Open Folder…", "mod-o"), lotus.api.Menu.item("Go to File…", "mod-p"),
                        lotus.api.Menu.separator(), lotus.api.Menu.item("Save", "mod-s"),
                        lotus.api.Menu.item("Save As…", "mod-shift-s"), lotus.api.Menu.separator(),
                        lotus.api.Menu.item("Close Tab", "mod-w")),
                lotus.api.Menu.edit(),
                lotus.api.Menu.of("Find", lotus.api.Menu.item("Find and Replace…", "mod-f"),
                        lotus.api.Menu.item("Find Next", "mod-g"), lotus.api.Menu.item("Find Previous", "mod-shift-g"), lotus.api.Menu.item("Find in Files…", "mod-shift-f"),
                        lotus.api.Menu.separator(), lotus.api.Menu.item("Match Case", "mod-alt-c"),
                        lotus.api.Menu.item("Whole Word", "mod-alt-w"), lotus.api.Menu.item("Regular Expression", "mod-alt-r"),
                        lotus.api.Menu.item("In Selection", "mod-alt-l"), lotus.api.Menu.separator(),
                        lotus.api.Menu.item("Go to Line…", "mod-l"),
                        lotus.api.Menu.item("Go to Symbol in File…", "mod-shift-o"),
                        lotus.api.Menu.item("Go to Symbol in Project…", "mod-t"), lotus.api.Menu.separator(),
                        lotus.api.Menu.item("Go to Next Reference", "f4"),
                        lotus.api.Menu.item("Go to Previous Reference", "shift-f4")),
                lotus.api.Menu.of("View", lotus.api.Menu.item("Command Palette…", "mod-shift-p"), lotus.api.Menu.separator(),
                        lotus.api.Menu.item("Folder Panel", "mod-b"), lotus.api.Menu.item("Terminal", "ctrl-backquote"),
                        lotus.api.Menu.separator(),
                        lotus.api.Menu.item("Next Tab", "ctrl-tab"), lotus.api.Menu.item("Previous Tab", "ctrl-shift-tab"),
                        lotus.api.Menu.separator(), lotus.api.Menu.item("Split Right", "mod-backslash"),
                        lotus.api.Menu.item("Split Down", "mod-shift-backslash"),
                        lotus.api.Menu.item("Focus Next Pane", "ctrl-alt-right"),
                        lotus.api.Menu.item("Focus Previous Pane", "ctrl-alt-left"),
                        lotus.api.Menu.item("Close Pane", "ctrl-alt-backslash"),
                        lotus.api.Menu.separator(), lotus.api.Menu.item("Use Tab's Theme for Syntax Colours", "mod-shift-t")),
                lotus.api.Menu.of("Terminal", lotus.api.Menu.item("New Terminal", "ctrl-shift-backquote"),
                        lotus.api.Menu.separator(), lotus.api.Menu.item("Run Task…", "alt-shift-t"),
                        lotus.api.Menu.item("Rerun Last Task", "alt-t")));
        assertThat(Lotuspad.MENUS).isEqualTo(old);
    }

    @Example
    void theAgentViewBindsTheSameKeysAsBefore() {
        sameKeysAsBefore(agent().state());
    }

    @Example
    void theEditorWithNoFileBindsTheSameKeysAsBefore() {
        var m = editor().state();
        assertThat(m.active()).isNegative();
        assertThat(m.doc()).isEmpty();
        sameKeysAsBefore(m);
    }

    @Example
    void theEditorWithAFileBindsTheSameKeysAsBefore() {
        var m = editorWithFile().state();
        assertThat(m.active()).isEqualTo(1);
        assertThat(m.doc().flatMap(Pad.Doc::path)).isPresent();
        assertThat(PadCommands.REGISTRY.keys(PadCommands.KEYS, Keymap.Context.APP, m))
                .contains(new CommandRegistry.Key<>("f2", new Menus.RenameStart(m.doc().orElseThrow().path().orElseThrow())),
                        new CommandRegistry.Key<>("mod-alt-t", new Menus.CloseOthers(m.active())));
        sameKeysAsBefore(m);
    }

    @Example
    void theWindowRootCarriesTheRegistryKeys() {
        var app = editorWithFile();
        var expected = PadCommands.REGISTRY.keys(PadCommands.KEYS, Keymap.Context.APP, app.state()).stream()
                .map(k -> new Handler.OnKey<Msg>(k.keystroke(), k.message())).toList();
        assertThat(app.measured().root().content()).isInstanceOf(Node.Box.class);
        var box = (Node.Box<Msg>) app.measured().root().content();
        assertThat(box.handlers().stream().filter(h -> h instanceof Handler.OnKey<Msg>).toList()).isEqualTo(expected);
        var dump = app.dump();
        for (var k : expected) {
            assertThat(dump).contains("onKey(" + k.keystroke() + ")=" + k.message());
        }
    }

    private static void sameKeysAsBefore(Model m) {
        var now = PadCommands.REGISTRY.keys(PadCommands.KEYS, Keymap.Context.APP, m);
        var before = oldKeys(m);
        assertThat(now).hasSameSizeAs(before);
        for (var p : PLATFORMS) {
            assertThat(resolved(now.stream().map(k -> Map.entry(k.keystroke(), k.message())).toList(), p)).as("%s", p)
                    .isEqualTo(resolved(before, p));
        }
    }

    private static Set<Map.Entry<Keystroke, Msg>> resolved(List<Map.Entry<String, Msg>> keys, Platform p) {
        return keys.stream().map(e -> Map.entry(Keystroke.parse(e.getKey(), p), e.getValue())).collect(Collectors.toSet());
    }

    private static List<Map.Entry<String, Msg>> oldKeys(Model m) {
        boolean agent = m.harness().view() == Harness.View.AGENT;
        var box = new ArrayList<Map.Entry<String, Msg>>();
        box.add(Map.entry("mod-n", agent ? new Harness.NewSession() : new Pad.NewDoc()));
        box.add(Map.entry("mod-shift-a", new Harness.ShowView(Harness.View.AGENT)));
        box.add(Map.entry("mod-shift-e", new Harness.ShowView(Harness.View.EDITOR)));
        box.add(Map.entry("mod-period", new Harness.Stop()));
        box.add(Map.entry("mod-comma", new Settings.Show(Settings.Section.MODEL)));
        box.add(Map.entry("mod-o", new Pad.OpenFolder()));
        box.add(Map.entry("mod-p", new Pad.QuickShow()));
        box.add(Map.entry("mod-s", new Pad.Save()));
        box.add(Map.entry("mod-shift-s", new Pad.SaveAsShow()));
        box.add(Map.entry("mod-w", new Pad.CloseActive()));
        box.add(Map.entry("mod-f", new Pad.FindShow()));
        box.add(Map.entry("mod-alt-f", new Pad.FindShow()));
        box.add(Map.entry("mod-g", new Pad.FindNext()));
        box.add(Map.entry("mod-shift-g", new Pad.FindPrev()));
        box.add(Map.entry("mod-b", new Pad.ToggleSidebar()));
        box.add(Map.entry("ctrl-tab", new Pad.Cycle(1)));
        box.add(Map.entry("ctrl-shift-tab", new Pad.Cycle(-1)));
        box.add(Map.entry("escape", new Pad.PanelClose()));
        box.add(Map.entry("mod-q", new Pad.Quit()));
        box.add(Map.entry("mod-shift-t", new Pad.UseSyntax()));
        box.add(Map.entry("mod-shift-p", new Palette.Show()));
        box.add(Map.entry("ctrl-space", new Code.Complete()));
        box.add(Map.entry("f12", new Code.Define()));
        box.add(Map.entry("shift-f12", new Code.FindReferences()));
        box.add(Map.entry("ctrl-minus", new Code.Back()));
        box.add(Map.entry("ctrl-shift-minus", new Code.Forward()));
        box.add(Map.entry("shift-alt-f", new Code.Format()));
        box.add(Map.entry("mod-alt-b", new Harness.ToggleRight()));
        box.add(Map.entry("mod-backslash", new Panes.SplitPane(lotus.api.Axis.ROW)));
        box.add(Map.entry("mod-shift-backslash", new Panes.SplitPane(lotus.api.Axis.COLUMN)));
        box.add(Map.entry("ctrl-alt-right", new Panes.FocusNext(1)));
        box.add(Map.entry("ctrl-alt-left", new Panes.FocusNext(-1)));
        box.add(Map.entry("ctrl-alt-backslash", new Panes.ClosePane()));
        box.add(Map.entry("mod-alt-t", m.active() >= 0 ? new Menus.CloseOthers(m.active()) : new Pad.PanelClose()));
        box.add(Map.entry("f2", m.doc().flatMap(Pad.Doc::path).<Msg>map(Menus.RenameStart::new).orElse(new Pad.PanelClose())));
        box.add(Map.entry("mod-shift-m", new Code.ShowProblems()));
        box.add(Map.entry("mod-alt-c", new FindBar.Switch(FindBar.Option.MATCH_CASE)));
        box.add(Map.entry("mod-alt-w", new FindBar.Switch(FindBar.Option.WHOLE_WORD)));
        box.add(Map.entry("mod-alt-r", new FindBar.Switch(FindBar.Option.REGEX)));
        box.add(Map.entry("mod-alt-l", new FindBar.Switch(FindBar.Option.IN_SELECTION)));
        box.add(Map.entry("mod-f12", new Code.Implement()));
        box.add(Map.entry("alt-f12", new Code.TypeDefine()));
        box.add(Map.entry("shift-mod-space", new Code.AskSignature()));
        box.add(Map.entry("shift-f6", new Code.RenameSymbol()));
        box.add(Map.entry("alt-enter", new Code.QuickFix()));
        box.add(Map.entry("mod-l", new Pad.GoToLineShow())); // was ctrl-g, which is Find Next where Control is mod
        box.add(Map.entry("mod-shift-o", new Symbols.ShowInFile()));
        box.add(Map.entry("mod-t", new Symbols.ShowInProject()));
        for (int i = 1; i <= 9; i++) {
            box.add(Map.entry("mod-" + i, new Pad.Show(i - 1)));
        }
        // bound since, in Zed's keys, none of them taking one above
        box.add(Map.entry("alt-shift-f12", new Code.FindReferences()));
        box.add(Map.entry("alt-shift-h", new Code.ShowCalls(true)));
        // the terminal and the task runner (4.9, 4.12)
        box.add(Map.entry("ctrl-backquote", new Terminals.Toggle()));
        box.add(Map.entry("ctrl-shift-backquote", new Terminals.NewShell(java.util.Optional.empty())));
        box.add(Map.entry("alt-shift-t", new Tasks.Show()));
        box.add(Map.entry("mod-shift-f", new ProjectSearch.Show())); // find in files (2.2)
        box.add(Map.entry("alt-t", new Tasks.RerunLast()));
        if (m.doc().flatMap(Pad.Doc::path).isPresent()) {
            box.add(Map.entry("mod-shift-period", new Harness.MentionLines())); // Add to Agent Thread, ⌘>
            box.add(Map.entry("mod-k", new InlineEdit.Show())); // inline assist, as Zed and Cursor bind it
        }
        return box;
    }
}
