package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.MenuEntry;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The editor's right-click menu and what its items do, headless, with a scripted server and a scripted git. */
class TextMenuTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("text-menu").toRealPath();
        Files.writeString(root.resolve("main.py"), "import os\nos.\nprint(os)\n");
        Files.writeString(root.resolve("lib.py"), "def greet():\n    pass\n");
        Files.writeString(root.resolve("notes.txt"), "alpha\nbeta\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static Lsp.Span span(int l1, int c1, int l2, int c2) {
        return new Lsp.Span(new Lsp.Pos(l1, c1), new Lsp.Pos(l2, c2));
    }

    /** A Python server that records what it is asked and answers what a test says. */
    class Scripted implements LanguagePort {
        final List<String> asks = new ArrayList<>();
        List<Lsp.Location> declarations = List.of();
        List<Lsp.Call> incoming = List.of();
        List<Lsp.Call> outgoing = List.of();
        List<Lsp.Edit> rangeEdits = List.of();
        boolean failing;

        @Override
        public Optional<String> language(Path file) {
            return file.toString().endsWith(".py") ? Optional.of("python") : Optional.empty();
        }

        @Override
        public void open(Path r, Path file, String text, long seq) {
        }

        @Override
        public void change(Path r, Path file, String text, long seq) {
        }

        @Override
        public void save(Path file, long seq) {
        }

        @Override
        public void close(Path file, long seq) {
        }

        @Override
        public List<Lsp.Completion> complete(Path file, Lsp.Pos at) {
            return List.of();
        }

        @Override
        public Optional<String> hover(Path file, Lsp.Pos at) {
            return Optional.empty();
        }

        @Override
        public List<Lsp.Location> definition(Path file, Lsp.Pos at) {
            return List.of();
        }

        @Override
        public List<Lsp.Location> declaration(Path file, Lsp.Pos at) throws IOException {
            asks.add("declaration " + file.getFileName() + " " + at.line() + ":" + at.character());
            if (failing) {
                throw new IOException("server gone");
            }
            return declarations;
        }

        @Override
        public List<Lsp.Call> incomingCalls(Path file, Lsp.Pos at) throws IOException {
            asks.add("incoming " + file.getFileName() + " " + at.line() + ":" + at.character());
            if (failing) {
                throw new IOException("server gone");
            }
            return incoming;
        }

        @Override
        public List<Lsp.Call> outgoingCalls(Path file, Lsp.Pos at) throws IOException {
            asks.add("outgoing " + file.getFileName() + " " + at.line() + ":" + at.character());
            if (failing) {
                throw new IOException("server gone");
            }
            return outgoing;
        }

        @Override
        public List<Lsp.Edit> formatRange(Path file, Lsp.Span range, int tabSize, boolean spaces) throws IOException {
            asks.add("range " + file.getFileName() + " " + range.start().line() + ":" + range.start().character() + "-"
                    + range.end().line() + ":" + range.end().character() + " tab=" + tabSize + " spaces=" + spaces);
            if (failing) {
                throw new IOException("server gone");
            }
            return rangeEdits;
        }

        @Override
        public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
            asks.add("format");
            return List.of();
        }

        @Override
        public void events(Consumer<Lsp.Event> emit) {
        }
    }

    private Pad.Env env(Scripted port) {
        return new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, port);
    }

    /** A desktop that remembers what was copied and what it was asked to show. */
    static final class Desk implements Pad.Shell {
        final List<String> copied = java.util.Collections.synchronizedList(new ArrayList<>());
        final List<String> shown = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public void reveal(Path file) {
            shown.add("reveal " + file.getFileName());
        }

        @Override
        public void trash(Path file) {
        }

        @Override
        public void copy(String text) {
            copied.add(text);
        }

        @Override
        public void terminal(Path folder) {
            shown.add("terminal " + folder.getFileName());
        }
    }

    private Pad.Env env(Scripted port, Pad.Shell shell, lotus.git.GitPort git) {
        return new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                shell, List::of, port, SessionStore.NONE, git);
    }

    private Headless<Pad.Model, Pad.Msg> pad(Scripted port) {
        return pad(port, env(port));
    }

    private Headless<Pad.Model, Pad.Msg> pad(Scripted port, Pad.Env env) {
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                        Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private static List<MenuEntry.Item<Pad.Msg>> items(Pad.Model m, boolean served) {
        return Menus.text(m, served, "Reveal in Finder").stream()
                .filter(e -> e instanceof MenuEntry.Item<Pad.Msg>).map(e -> (MenuEntry.Item<Pad.Msg>) e).toList();
    }

    // ---- 1. Go to Declaration ---------------------------------------------------------------------

    /** The key-less menu item asks at the caret and goes where the server says, and Go Back comes back. */
    @Example
    void goToDeclarationAsksAtTheCaretAndJumpsThere() {
        var port = new Scripted();
        port.declarations = List.of(new Lsp.Location(root.resolve("lib.py"), span(0, 4, 0, 9)));
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key("right").settle();
        app.send(new Menus.ShowMenu(new Menus.Text(), new Anchor(300, 300, 1200, 800))).settle();
        app.press("Go to Declaration").settle();
        assertThat(port.asks).containsExactly("declaration main.py 1:1");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(4, 9));
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
    }

    @Example
    void noDeclarationIsSaidAndAFailureSaysWhatFailed() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.send(new Code.Declare()).settle();
        assertThat(app.dump()).contains("No declaration found");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
        port.failing = true;
        app.send(new Code.Declare()).settle();
        assertThat(app.dump()).contains("Go to declaration failed").contains("server gone");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
    }

    @Example
    void declarationIsDisabledWithoutAServerForTheFile() {
        var port = new Scripted();
        var app = pad(port).doubleClick("notes.txt").settle();
        app.send(new Menus.ShowMenu(new Menus.Text(), new Anchor(300, 300, 1200, 800))).settle();
        assertThat(app.state().menu().orElseThrow().target()).isEqualTo(new Menus.Text(false));
        assertThat(items(app.state(), false)).filteredOn(i -> i.label().equals("Go to Declaration"))
                .singleElement().satisfies(i -> assertThat(i.enabled()).isFalse());
        app.press("Go to Declaration").settle(); // disabled: it asks nothing
        assertThat(port.asks).isEmpty();
    }

    // ---- 2. incoming and outgoing calls -----------------------------------------------------------

    private Lsp.Call call(String name, String file, int line) {
        return new Lsp.Call(name, new Lsp.Location(root.resolve(file), span(line, 4, line, 4 + name.length())));
    }

    /** The key asks at the caret; the list bar says which calls these are and for what, and a click jumps there. */
    @Example
    void incomingCallsAreListedWithTheirNameFileAndLineAndAClickJumpsThere() {
        var port = new Scripted();
        port.incoming = List.of(call("greet", "lib.py", 0), call("main", "main.py", 2));
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key("right").key("alt-shift-h").settle();
        assertThat(port.asks).containsExactly("incoming main.py 1:1");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.REFERENCES);
        assertThat(app.dump()).contains("text \"Incoming calls to os\"").contains("text \"greet\"")
                .contains("text \"lib.py 1:5\"").contains("text \"main\"").contains("text \"main.py 3:5\"");
        app.press("greet").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(4, 9));
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
    }

    @Example
    void outgoingCallsComeFromTheMenuWithTheirOwnTitle() {
        var port = new Scripted();
        port.outgoing = List.of(call("greet", "lib.py", 0));
        var app = pad(port).doubleClick("main.py").settle();
        app.send(new Menus.ShowMenu(new Menus.Text(), new Anchor(300, 300, 1200, 800))).settle();
        app.press("Show Outgoing Calls").settle();
        assertThat(port.asks).containsExactly("outgoing main.py 0:0");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.REFERENCES);
        assertThat(app.dump()).contains("text \"Outgoing calls from import\"").contains("text \"greet\"");
        assertThat(app.state().menu()).isEmpty();
    }

    @Example
    void noCallsIsSaidAndAFailureSaysWhatFailed() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.send(new Code.ShowCalls(false)).settle();
        assertThat(app.dump()).contains("No outgoing calls found");
        assertThat(app.state().panel()).isNotEqualTo(Pad.Panel.REFERENCES);
        port.failing = true;
        app.send(new Code.ShowCalls(true)).settle();
        assertThat(app.dump()).contains("Show incoming calls failed").contains("server gone");
        assertThat(app.state().panel()).isNotEqualTo(Pad.Panel.REFERENCES);
    }

    /** An answer for text or a caret the user has moved past changes nothing. */
    @Example
    void aStaleCallListChangesNothing() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        var d = app.state().doc().orElseThrow();
        var calls = lotus.api.Result.ok(List.of(call("greet", "lib.py", 0)));
        app.send(new Code.Called(d.id(), "import os\n", d.caret().index(), true, "os", calls)).settle();
        app.send(new Code.Called(d.id(), d.text(), d.caret().index() + 1, true, "os", calls)).settle();
        app.send(new Code.Called(d.id() + 1, d.text(), d.caret().index(), true, "os", calls)).settle();
        assertThat(app.state().panel()).isNotEqualTo(Pad.Panel.REFERENCES);
        assertThat(app.state().code().refs().rows()).isEmpty();
        app.send(new Code.Called(d.id(), d.text(), d.caret().index(), true, "os", calls)).settle();
        assertThat(app.state().code().refs().rows()).hasSize(1);
    }

    /** Find References names its symbol in its title too. */
    @Example
    void theReferencesTitleNamesTheSymbol() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key("down").key("right").settle();
        app.send(new Code.Referenced("os", lotus.api.Result.ok(List.of(new Code.Ref(
                new Lsp.Location(root.resolve("lib.py"), span(0, 4, 0, 9)), "def greet():"))))).settle();
        assertThat(app.dump()).contains("text \"References to os\"").contains("text \"def greet():\"");
    }

    // ---- 3. Format Selection and selections made backwards ----------------------------------------

    private static Lsp.Edit edit(int l1, int c1, int l2, int c2, String text) {
        return new Lsp.Edit(span(l1, c1, l2, c2), text);
    }

    /** From line 1 down to the end: the lines 1 and 2 whole, selected forwards. */
    private Headless<Pad.Model, Pad.Msg> selectedForwards(Scripted port) {
        var app = pad(port).doubleClick("main.py").settle();
        return app.key("down").key("shift-down").key("shift-down").settle();
    }

    /** The same text selected the other way: the caret ends at the start, the anchor at the end. */
    private Headless<Pad.Model, Pad.Msg> selectedBackwards(Scripted port) {
        var app = pad(port).doubleClick("main.py").settle();
        return app.key("down").key("cmd-down").key("shift-up").key("shift-up").settle();
    }

    private void openMenu(Headless<Pad.Model, Pad.Msg> app) {
        app.send(new Menus.ShowMenu(new Menus.Text(), new Anchor(300, 300, 1200, 800))).settle();
    }

    @Example
    void theModelKnowsWhereASelectionMadeBackwardsStarts() {
        var forwards = selectedForwards(new Scripted()).state().doc().orElseThrow().caret();
        var backwards = selectedBackwards(new Scripted()).state().doc().orElseThrow().caret();
        assertThat(forwards.backwards()).isFalse();
        assertThat(backwards.backwards()).isTrue();
        assertThat(backwards.index()).isEqualTo(10);
        assertThat(backwards.anchor()).isEqualTo(24);
        assertThat(new int[] {forwards.start(), forwards.end()}).containsExactly(10, 24);
        assertThat(new int[] {backwards.start(), backwards.end()}).containsExactly(10, 24);
    }

    /** The selected lines go out whole, whichever way the selection was made. */
    @Example
    void formatSelectionAsksForTheSelectedLinesForwardsOrBackwards() {
        var port = new Scripted();
        var app = selectedBackwards(port);
        openMenu(app);
        app.press("Format Selection").settle();
        assertThat(port.asks).containsExactly("range main.py 1:0-2:9 tab=4 spaces=true");
        var other = new Scripted();
        selectedForwards(other).send(new Code.FormatSelection()).settle();
        assertThat(other.asks).isEqualTo(port.asks);
    }

    @Example
    void formatSelectionAppliesTheEditsInOneUndoStepWithLfOnly() {
        var port = new Scripted();
        port.rangeEdits = List.of(edit(1, 0, 1, 3, "os.\r\n"), edit(2, 0, 2, 9, "print( os )"));
        var app = selectedForwards(port);
        app.send(new Code.FormatSelection()).settle();
        assertThat(app.state().doc().orElseThrow().text()).isEqualTo("import os\nos.\n\nprint( os )\n");
        assertThat(app.state().notice()).isEqualTo("Formatted");
        app.key("mod-z").settle();
        assertThat(app.state().doc().orElseThrow().text()).isEqualTo("import os\nos.\nprint(os)\n");
    }

    @Example
    void formatSelectionWithNothingSelectedIsDisabledAndSaysSo() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle().key("down").settle();
        openMenu(app);
        assertThat(items(app.state(), true)).filteredOn(i -> i.label().equals("Format Selection")).singleElement()
                .satisfies(i -> assertThat(i.enabled()).isFalse());
        assertThat(PadCommands.REGISTRY.find(Command.Id.of("code.format-selection")).orElseThrow().enabled(app.state()))
                .isFalse();
        app.send(new Code.FormatSelection()).settle();
        assertThat(port.asks).isEmpty();
        assertThat(app.state().notice()).contains("Select some lines");
    }

    @Example
    void aStaleFormattedAnswerChangesNothingAndAFailureSaysWhatFailed() {
        var port = new Scripted();
        var app = selectedForwards(port);
        var d = app.state().doc().orElseThrow();
        app.send(new Code.Formatted(d.id(), "something else", lotus.api.Result.ok(List.of(edit(0, 0, 0, 0, "# x\n")))))
                .settle();
        assertThat(app.state().doc().orElseThrow().text()).isEqualTo(d.text());
        port.failing = true;
        app.send(new Code.FormatSelection()).settle();
        assertThat(app.dump()).contains("Could not format").contains("server gone");
        assertThat(app.state().doc().orElseThrow().text()).isEqualTo(d.text());
    }

    @Example
    void aServerThatCannotFormatARangeSaysSo() {
        var app = selectedForwards(new Scripted() {
            @Override
            public List<Lsp.Edit> formatRange(Path file, Lsp.Span range, int tabSize, boolean spaces) throws IOException {
                throw new IOException("the language server cannot format a selection");
            }
        });
        app.send(new Code.FormatSelection()).settle();
        assertThat(app.dump()).contains("the language server cannot format a selection");
    }

    /** Shift-Option-F still reaches the focused editor, now through the key map's Option-letter captures. */
    @Example
    void shiftOptionFStillFormatsWithTheEditorFocused() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle().key("down").key("shift-alt-f").settle();
        assertThat(port.asks).containsExactly("format");
    }

    // ---- 4. Add to Agent Thread ---------------------------------------------------------------------

    @Example
    void addToAgentThreadWritesTheSelectedLinesIntoTheComposerAndShowsTheAgent() {
        for (var app : List.of(selectedForwards(new Scripted()), selectedBackwards(new Scripted()))) {
            openMenu(app);
            app.press("Add to Agent Thread").settle();
            assertThat(app.state().harness().draft()).isEqualTo("@main.py:2-3 ");
            assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
            assertThat(app.state().menu()).isEmpty();
        }
    }

    @Example
    void withNothingSelectedItIsTheCaretsLineAndAfterTheTextAlreadyThere() {
        var app = pad(new Scripted()).doubleClick("main.py").settle().key("down").settle();
        app.send(new Harness.Draft("Why does")).settle();
        app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        app.key("mod-shift-period").settle();
        assertThat(app.state().harness().draft()).isEqualTo("Why does @main.py:2 ");
        assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
    }

    @Example
    void theKeyAddsTheLinesAndAgentStopKeepsItsOwnKey() {
        var app = pad(new Scripted()).doubleClick("main.py").settle().key("mod-shift-period").settle();
        assertThat(app.state().harness().draft()).isEqualTo("@main.py:1 ");
        assertThat(PadCommands.KEYS.first(Keymap.Context.APP, Command.Id.of("agent.stop")).map(Object::toString))
                .contains("mod-period");
    }

    @Example
    void aReferenceIsPathColonLinesWithQuotesForSpaces() {
        assertThat(Harness.mention("", "src/A.java", 12, 20)).isEqualTo("@src/A.java:12-20 ");
        assertThat(Harness.mention("see", "src/A.java", 7, 7)).isEqualTo("see @src/A.java:7 ");
        assertThat(Harness.mention("a\n", "my dir/A b.java", 1, 3)).isEqualTo("a\n@\"my dir/A b.java\":1-3 ");
        assertThat(Harness.mention("", "src/A.java")).isEqualTo("@src/A.java ");
    }

    @Example
    void aFileWithUnsavedChangesIsReferencedWithAWarningAndOneWithNoPathIsRefused() {
        var app = pad(new Scripted()).doubleClick("main.py").settle().key("down").type("x").settle();
        app.send(new Harness.MentionLines()).settle();
        assertThat(app.state().harness().draft()).isEqualTo("@main.py:2 ");
        assertThat(app.state().notice()).contains("Unsaved changes");
        var blank = pad(new Scripted()).send(new Pad.NewDoc()).settle();
        blank.send(new Harness.MentionLines()).settle();
        assertThat(blank.state().harness().draft()).isEmpty();
        assertThat(blank.dump()).contains("Save the file first");
    }

    // ---- 5. Copy and Trim -----------------------------------------------------------------------------

    @Example
    void copyAndTrimCopiesTheSelectedLinesOutOfTheirNesting() throws IOException {
        Files.writeString(root.resolve("indented.py"), "class A:\n    def f(self):  \n        return 1\n\n    def g(self):\n        pass\n");
        var desk = new Desk();
        var port = new Scripted();
        var app = pad(port, env(port, desk, lotus.git.GitPort.NONE)).doubleClick("indented.py").settle();
        app.key("down").key("shift-down").key("shift-down").key("shift-down").key("shift-down").settle();
        openMenu(app);
        app.press("Copy and Trim").settle();
        assertThat(desk.copied).containsExactly("def f(self):\n    return 1\n\ndef g(self):");
        assertThat(app.dump()).contains("4 lines without their indentation");
        assertThat(app.state().menu()).isEmpty();
    }

    @Example
    void copyAndTrimIsDisabledWithNothingSelectedAndCopiesNothing() {
        var desk = new Desk();
        var port = new Scripted();
        var app = pad(port, env(port, desk, lotus.git.GitPort.NONE)).doubleClick("main.py").settle().key("down").settle();
        assertThat(items(app.state(), true)).filteredOn(i -> i.label().equals("Copy and Trim")).singleElement()
                .satisfies(i -> assertThat(i.enabled()).isFalse());
        app.send(new Menus.CopyTrimmed()).settle();
        assertThat(desk.copied).isEmpty();
        assertThat(app.state().notice()).contains("Select some lines");
    }

    // ---- 6. Reveal in Finder and Open in Terminal -------------------------------------------------------

    @Example
    void theFileCanBeRevealedAndATerminalOpenedInItsFolder() throws IOException {
        Files.createDirectories(root.resolve("pkg"));
        Files.writeString(root.resolve("pkg/mod.py"), "x = 1\n");
        var desk = new Desk();
        var port = new Scripted();
        var app = pad(port, env(port, desk, lotus.git.GitPort.NONE)).send(new Pad.Open(root.resolve("pkg/mod.py"), true)).settle();
        openMenu(app);
        app.press(Menus.finder()).settle();
        openMenu(app);
        app.press("Open in Terminal").settle();
        assertThat(desk.shown).containsExactly("reveal mod.py", "terminal pkg");
        assertThat(app.state().menu()).isEmpty();
    }

    @Example
    void aFileWithNoPathHasNeitherAndTheyAreDisabledNotHidden() {
        var port = new Scripted();
        var app = pad(port).send(new Pad.NewDoc()).settle();
        assertThat(items(app.state(), false)).filteredOn(i -> i.label().equals(Menus.finder())
                        || i.label().equals("Open in Terminal"))
                .hasSize(2).allSatisfy(i -> assertThat(i.enabled()).isFalse());
        assertThat(PadCommands.REGISTRY.find(Command.Id.of("file.reveal")).orElseThrow().enabled(app.state())).isFalse();
    }
}
