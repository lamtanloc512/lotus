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
        public void change(Path r, Path file, lotus.api.Rope text, long seq) {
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
        return Menus.text(m, served).stream()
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
        TestKeys.press(app.key("down").key("right"), "code.incoming-calls").settle();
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
        app.send(new Code.Called(d.id(), lotus.api.Rope.of("import os\n"), d.caret().index(), true, "os", calls)).settle();
        app.send(new Code.Called(d.id(), d.text(), d.caret().index() + 1, true, "os", calls)).settle();
        app.send(new Code.Called(d.id() + 1, d.text(), d.caret().index(), true, "os", calls)).settle();
        assertThat(app.state().panel()).isNotEqualTo(Pad.Panel.REFERENCES);
        assertThat(((Code.Places) app.state().code().refs()).rows()).isEmpty();
        app.send(new Code.Called(d.id(), d.text(), d.caret().index(), true, "os", calls)).settle();
        assertThat(((Code.Places) app.state().code().refs()).rows()).hasSize(1);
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
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.\n\nprint( os )\n");
        assertThat(app.state().notice()).isEqualTo("Formatted");
        app.key("mod-z").settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.\nprint(os)\n");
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
        app.send(new Code.Formatted(d.id(), lotus.api.Rope.of("something else"), lotus.api.Result.ok(List.of(edit(0, 0, 0, 0, "# x\n")))))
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
        var user = UserKeys.parse("alt-shift-f = code.format").fold(k -> new UserKeys(Optional.empty(), k, List.of()),
                e -> { throw new AssertionError(e); });
        var app = Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env(port), PadView.Chrome.PLAIN,
                        Prefs.DEFAULT, user), Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle().doubleClick("main.py").settle().key("down")
                .key("alt-shift-f").settle();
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
                .contains("mod-alt-period");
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

    // ---- git beside the text ----------------------------------------------------------------------------

    private static final String HEAD = "1111111111111111111111111111111111111111";

    /** A pad in a scripted repository whose origin is on GitHub, and what it copies. */
    private Headless<Pad.Model, Pad.Msg> inRepository(ScriptedGit git, Desk desk) {
        git.remotes = List.of(new lotus.git.Git.Remote("origin", "git@github.com:owner/repo.git"));
        var port = new Scripted();
        return pad(port, env(port, desk, git)).doubleClick("main.py").settle();
    }

    private static lotus.git.Git.Commit commit(String oid, String subject) {
        return new lotus.git.Git.Commit(oid, "Ada Lovelace", "ada@example.com", java.time.Instant.ofEpochSecond(1_700_000_000L),
                subject);
    }

    private static List<MenuEntry.Item<Pad.Msg>> gitItems(Pad.Model m) {
        return items(m, true).stream().filter(i -> i.label().equals("Copy Permalink to Line")
                || i.label().equals("View File History")).toList();
    }

    // ---- 7. Copy Permalink to Line ----------------------------------------------------------------------

    @Example
    void theMenuCopiesALinkToTheCaretLineAtTheCommitHeadIsOn() {
        var desk = new Desk();
        var app = inRepository(new ScriptedGit(root), desk).key("down").settle();
        openMenu(app);
        app.press("Copy Permalink to Line").settle();
        assertThat(desk.copied).containsExactly("https://github.com/owner/repo/blob/" + HEAD + "/main.py#L2");
        assertThat(app.dump()).contains("https://github.com/owner/repo/blob/");
        assertThat(app.state().menu()).isEmpty();
    }

    @Example
    void aSelectionMadeEitherWayGivesTheRangeOfItsLines() {
        for (boolean backwards : new boolean[] {false, true}) {
            var desk = new Desk();
            var app = inRepository(new ScriptedGit(root), desk);
            app = backwards ? app.key("down").key("cmd-down").key("shift-up").key("shift-up").settle()
                    : app.key("down").key("shift-down").key("shift-down").settle();
            app.send(new FileGit.CopyPermalink()).settle();
            assertThat(desk.copied).as("backwards " + backwards)
                    .containsExactly("https://github.com/owner/repo/blob/" + HEAD + "/main.py#L2-L3");
        }
    }

    @Example
    void aFileWithUncommittedChangesStillGetsALinkAndTheNoticeSaysSo() {
        var desk = new Desk();
        var git = new ScriptedGit(root).entries(new lotus.git.Git.Changed("main.py", lotus.git.Git.Change.UNMODIFIED,
                lotus.git.Git.Change.MODIFIED));
        var app = inRepository(git, desk);
        app.send(new FileGit.CopyPermalink()).settle();
        assertThat(desk.copied).containsExactly("https://github.com/owner/repo/blob/" + HEAD + "/main.py#L1");
        assertThat(app.state().notice()).contains("changes not committed");
        var clean = new Desk();
        inRepository(new ScriptedGit(root), clean).send(new FileGit.CopyPermalink()).settle();
        assertThat(clean.copied).hasSize(1);
    }

    @Example
    void theOriginRemoteIsUsedElseTheFirst() {
        var git = new ScriptedGit(root);
        git.remotes = List.of(new lotus.git.Git.Remote("alpha", "https://bitbucket.org/w/r.git"),
                new lotus.git.Git.Remote("origin", "https://gitlab.com/g/p.git"));
        var desk = new Desk();
        var port = new Scripted();
        pad(port, env(port, desk, git)).doubleClick("main.py").settle().send(new FileGit.CopyPermalink()).settle();
        assertThat(desk.copied).containsExactly("https://gitlab.com/g/p/-/blob/" + HEAD + "/main.py#L1");
        var only = new ScriptedGit(root);
        only.remotes = List.of(new lotus.git.Git.Remote("alpha", "https://bitbucket.org/w/r.git"));
        var other = new Desk();
        pad(port, env(port, other, only)).doubleClick("main.py").settle().send(new FileGit.CopyPermalink()).settle();
        assertThat(other.copied).containsExactly("https://bitbucket.org/w/r/src/" + HEAD + "/main.py#lines-1");
    }

    @Example
    void anUnknownHostCopiesNothingAndSaysSo() {
        var git = new ScriptedGit(root);
        git.remotes = List.of(new lotus.git.Git.Remote("origin", "git@git.example.com:team/app.git"));
        var desk = new Desk();
        var port = new Scripted();
        var app = pad(port, env(port, desk, git)).doubleClick("main.py").settle();
        openMenu(app);
        app.press("Copy Permalink to Line").settle();
        assertThat(desk.copied).isEmpty();
        assertThat(app.dump()).contains("No permalink for this host").contains("git@git.example.com:team/app.git");
    }

    @Example
    void theGitItemsAreDisabledWithNoRepositoryOrNoRemoteAndStayInTheMenu() {
        var none = new ScriptedGit(root);
        none.repository = false;
        var port = new Scripted();
        var outside = pad(port, env(port, new Desk(), none)).doubleClick("main.py").settle();
        assertThat(gitItems(outside.state())).hasSize(2).allSatisfy(i -> assertThat(i.enabled()).isFalse());
        var noRemote = pad(port, env(port, new Desk(), new ScriptedGit(root))).doubleClick("main.py").settle();
        assertThat(gitItems(noRemote.state())).extracting(MenuEntry.Item::enabled).containsExactly(false, true);
        var full = inRepository(new ScriptedGit(root), new Desk());
        assertThat(gitItems(full.state())).extracting(MenuEntry.Item::enabled).containsExactly(true, true);
        assertThat(PadCommands.REGISTRY.find(Command.Id.of("git.permalink")).orElseThrow().enabled(outside.state())).isFalse();
        assertThat(PadCommands.REGISTRY.find(Command.Id.of("git.file-history")).orElseThrow().enabled(full.state())).isTrue();
    }

    @Example
    void noCommitYetAndAFailingGitAreSaidAndAStaleAnswerChangesNothing() {
        var desk = new Desk();
        var git = new ScriptedGit(root);
        var app = inRepository(git, desk);
        git.commit("");
        app.send(new FileGit.CopyPermalink()).settle();
        assertThat(app.dump()).contains("No commit yet");
        git.commit(HEAD);
        git.failing = true;
        app.send(new FileGit.CopyPermalink()).settle();
        assertThat(app.dump()).contains("Could not make a permalink").contains("scripted failure");
        var d = app.state().doc().orElseThrow();
        var ready = lotus.api.Result.<FileGit.Found>ok(new FileGit.Ready("git@github.com:o/r.git", HEAD, "main.py", false));
        app.send(new FileGit.Linked(d.id(), lotus.api.Rope.of("other text"), d.caret().start(), d.caret().end(), 1, 1, ready)).settle();
        app.send(new FileGit.Linked(d.id(), d.text(), d.caret().start() + 1, d.caret().end() + 1, 1, 1, ready)).settle();
        assertThat(desk.copied).isEmpty();
        app.send(new FileGit.Linked(d.id(), d.text(), d.caret().start(), d.caret().end(), 1, 1, ready)).settle();
        assertThat(desk.copied).hasSize(1);
    }

    // ---- 8. View File History ----------------------------------------------------------------------------

    private static final String C1 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String C2 = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    private ScriptedGit withHistory() {
        var git = new ScriptedGit(root);
        git.history.put("main.py", List.of(commit(C2, "Use os in main"), commit(C1, "Add main")));
        git.versions.put(C1 + ":main.py", "import os\n");
        git.versions.put(C2 + "^:main.py", "import os\n");
        git.versions.put(C2 + ":main.py", "import os\nos.\n");
        git.blamedBy = commit(C2, "Use os in main");
        return git;
    }

    @Example
    void theHistoryListsCommitsNewestFirstWithShortIdSubjectAuthorAndDate() {
        var git = withHistory();
        var app = inRepository(git, new Desk());
        openMenu(app);
        app.press("View File History").settle();
        assertThat(git.asked).contains("history main.py");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.REFERENCES);
        var date = FileGit.date(java.time.Instant.ofEpochSecond(1_700_000_000L));
        assertThat(app.dump()).contains("text \"History of main.py\"").contains("text \"bbbbbbb\"")
                .contains("text \"Use os in main\"").contains("text \"Ada Lovelace · " + date + "\"")
                .contains("text \"aaaaaaa\"").contains("text \"Add main\"");
        assertThat(app.dump().indexOf("Use os in main")).isLessThan(app.dump().indexOf("Add main"));
    }

    @Example
    void aClickOnACommitOpensTheDiffItMadeToTheFileInTheDialogAndEscapeClosesIt() {
        var git = withHistory();
        var app = inRepository(git, new Desk());
        app.send(new FileGit.ShowHistory()).settle();
        app.press("Use os in main").settle();
        assertThat(git.shown).contains(new lotus.git.Git.Ref(C2 + "^") + ":main.py", new lotus.git.Git.Ref(C2) + ":main.py");
        var dialog = (Harness.CommitView) app.state().harness().dialog().orElseThrow();
        assertThat(dialog.change().before()).isEqualTo("import os\n");
        assertThat(dialog.change().after()).isEqualTo("import os\nos.\n");
        assertThat(app.dump()).contains("text \"main.py\"").contains("text \"Use os in main\"").contains("text \"+1\"")
                .contains("text \"os.\"");
        app.key("escape").settle();
        assertThat(app.state().harness().dialog()).isEmpty();
    }

    @Example
    void theFirstCommitOfAFileIsAllAdded() {
        var git = withHistory();
        var app = inRepository(git, new Desk());
        app.send(new FileGit.ShowHistory()).settle();
        app.press("Add main").settle();
        var dialog = (Harness.CommitView) app.state().harness().dialog().orElseThrow();
        assertThat(dialog.change().before()).isEmpty();
        assertThat(dialog.change().after()).isEqualTo("import os\n");
        assertThat(dialog.change().counts()).containsExactly(1, 0);
    }

    @Example
    void noHistoryAFailureAndAnAnswerForAnotherFileAreEachHandled() {
        var git = withHistory();
        var app = inRepository(git, new Desk());
        git.history.clear();
        app.send(new FileGit.ShowHistory()).settle();
        assertThat(app.dump()).contains("No history yet");
        assertThat(app.state().panel()).isNotEqualTo(Pad.Panel.REFERENCES);
        git.failing = true;
        app.send(new FileGit.ShowHistory()).settle();
        assertThat(app.dump()).contains("Could not read the history").contains("scripted failure");
        var shown = new Code.Commits(root, root.resolve("lib.py"), "lib.py", List.of(commit(C1, "Add lib")));
        app.send(new FileGit.Historied(root.resolve("lib.py"), lotus.api.Result.ok(Optional.of(shown)))).settle();
        assertThat(app.state().panel()).as("lib.py is not the shown file").isNotEqualTo(Pad.Panel.REFERENCES);
        git.failing = false;
        git.versions.clear();
        app.send(new FileGit.OpenCommit(new Code.Commits(root, root.resolve("main.py"), "main.py", List.of()),
                commit(C1, "Add main"))).settle();
        assertThat(app.state().harness().dialog()).isPresent(); // the file is nowhere in the commit: shown as empty
    }

    // ---- the menu as a whole ------------------------------------------------------------------------------

    private static final List<List<String>> GROUPS = List.of(
            List.of("Go to Definition", "Go to Declaration", "Go to Type Definition", "Go to Implementation",
                    "Find References", "Show Incoming Calls", "Show Outgoing Calls", "Go to Symbol in File…",
                    "Go to Symbol in Project…", "Go Back", "Go Forward", "Show Problems"),
            List.of("Rename Symbol…", "Format Document", "Format Selection", "Quick Fix…", "Add to Agent Thread"),
            List.of("Cut", "Copy", "Copy and Trim", "Paste", "Select All", "Find and Replace…"),
            List.of(Menus.finder(), "Open in Terminal", "Copy Permalink to Line", "View File History",
                    "Show Commit for Line", "Compare with HEAD"));

    private static List<List<MenuEntry.Item<Pad.Msg>>> groups(Pad.Model m, boolean served) {
        var out = new ArrayList<List<MenuEntry.Item<Pad.Msg>>>();
        var group = new ArrayList<MenuEntry.Item<Pad.Msg>>();
        for (var e : Menus.text(m, served)) {
            if (e instanceof MenuEntry.Item<Pad.Msg> item) {
                group.add(item);
            } else {
                out.add(group);
                group = new ArrayList<>();
            }
        }
        out.add(group);
        return out;
    }

    private static List<String> enabled(Pad.Model m, boolean served) {
        return groups(m, served).stream().flatMap(List::stream).filter(MenuEntry.Item::enabled)
                .map(MenuEntry.Item::label).toList();
    }

    @Example
    void theMenuHasZedsFourGroupsInZedsOrderWithLotuspadsOwnItemsInTheirGroups() {
        var app = inRepository(new ScriptedGit(root), new Desk());
        var labels = groups(app.state(), true).stream().map(g -> g.stream().map(MenuEntry.Item::label).toList()).toList();
        assertThat(labels).isEqualTo(GROUPS);
        assertThat(labels.get(0).subList(0, 7)).containsExactly("Go to Definition", "Go to Declaration",
                "Go to Type Definition", "Go to Implementation", "Find References", "Show Incoming Calls",
                "Show Outgoing Calls");
    }

    @Example
    void withNoServerNoSelectionAndNoRepositoryTheItemsThatNeedThemAreDisabledAndTheShapeIsTheSame() {
        var port = new Scripted();
        var bare = pad(port).doubleClick("notes.txt").settle();
        assertThat(enabled(bare.state(), false)).containsExactly("Show Problems", "Add to Agent Thread", "Paste",
                "Select All", "Find and Replace…", Menus.finder(), "Open in Terminal");
        var full = inRepository(withHistory(), new Desk()).key("down").key("shift-down").settle()
                .advance(Blame.REST).settle(); // the line's blame is known once the text rests
        assertThat(enabled(full.state(), true)).containsExactlyElementsOf(GROUPS.stream().flatMap(List::stream)
                .filter(l -> !l.equals("Go Back") && !l.equals("Go Forward")).toList());
        var shape = Menus.text(bare.state(), false).stream().map(e -> e instanceof MenuEntry.Item<Pad.Msg> i ? i.label() : "-").toList();
        assertThat(Menus.text(full.state(), true).stream().map(e -> e instanceof MenuEntry.Item<Pad.Msg> i ? i.label() : "-").toList())
                .isEqualTo(shape);
    }

    @Example
    void eachGroupOfDisabledItemsFollowsItsOwnCondition() {
        var port = new Scripted();
        var served = pad(port).doubleClick("main.py").settle();
        assertThat(enabled(served.state(), true)).contains("Go to Definition", "Rename Symbol…", "Format Document",
                "Quick Fix…").doesNotContain("Format Selection", "Copy and Trim", "Cut", "Copy", "Copy Permalink to Line",
                "View File History", "Go Back");
        var selected = served.key("down").key("shift-down").settle();
        assertThat(enabled(selected.state(), true)).contains("Format Selection", "Copy and Trim", "Cut", "Copy");
        var noServer = pad(port).doubleClick("notes.txt").settle().key("down").key("shift-down").settle();
        assertThat(enabled(noServer.state(), false)).contains("Cut", "Copy", "Copy and Trim")
                .doesNotContain("Format Selection", "Go to Definition");
    }

    /** The key beside each item is the one the key map binds, written for this platform, never a string typed into the menu. */
    @Example
    void theKeysTheMenuShowAreTheKeyMapsWrittenForThePlatform() {
        var platform = Platform.current();
        var ids = new java.util.LinkedHashMap<String, String>();
        ids.put("Go to Definition", "code.definition");
        ids.put("Go to Declaration", "code.declaration");
        ids.put("Go to Type Definition", "code.type-definition");
        ids.put("Go to Implementation", "code.implementation");
        ids.put("Find References", "code.references");
        ids.put("Show Incoming Calls", "code.incoming-calls");
        ids.put("Show Outgoing Calls", "code.outgoing-calls");
        ids.put("Go to Symbol in File…", "go.symbol-in-file");
        ids.put("Go to Symbol in Project…", "go.symbol-in-project");
        ids.put("Go Back", "code.back");
        ids.put("Go Forward", "code.forward");
        ids.put("Show Problems", "code.problems");
        ids.put("Rename Symbol…", "code.rename-symbol");
        ids.put("Format Document", "code.format");
        ids.put("Format Selection", "code.format-selection");
        ids.put("Quick Fix…", "code.quick-fix");
        ids.put("Add to Agent Thread", "agent.add-selection");
        ids.put("Find and Replace…", "find.show");
        ids.put("Copy and Trim", "edit.copy-trimmed");
        ids.put("Open in Terminal", "file.open-terminal");
        ids.put("Copy Permalink to Line", "git.permalink");
        ids.put("View File History", "git.file-history");
        ids.put("Show Commit for Line", "git.line-commit");
        ids.put("Compare with HEAD", "git.compare-head");
        ids.put(Menus.finder(), "file.reveal");
        var pressed = java.util.Map.of("Cut", "mod-x", "Copy", "mod-c", "Paste", "mod-v", "Select All", "mod-a");
        var app = inRepository(withHistory(), new Desk());
        int checked = 0;
        for (var item : groups(app.state(), true).stream().flatMap(List::stream).toList()) {
            String expected;
            if (pressed.containsKey(item.label())) {
                expected = Keymap.Keys.parse(pressed.get(item.label())).resolve(platform).getFirst().label(platform);
            } else {
                expected = PadCommands.KEYS.shownAnywhere(Command.Id.of(ids.get(item.label())))
                        .map(k -> k.label(platform)).orElse("");
            }
            assertThat(item.shortcut()).as(item.label()).isEqualTo(expected);
            checked++;
        }
        assertThat(checked).isEqualTo(GROUPS.stream().mapToInt(List::size).sum());
        var shown = groups(app.state(), true).stream().flatMap(List::stream)
                .collect(java.util.stream.Collectors.toMap(MenuEntry.Item::label, MenuEntry.Item::shortcut));
        var key = (java.util.function.Function<String, String>) k -> Keymap.Keys.parse(k).label(platform);
        assertThat(shown).containsEntry("Go to Definition", key.apply("f12"))
                .containsEntry("Find References", key.apply("alt-shift-f12"))
                .containsEntry("Go to Implementation", platform == Platform.WINDOWS ? key.apply("mod-f12") : key.apply("shift-f12"))
                .containsEntry("Rename Symbol…", key.apply("f2"))
                .containsEntry("Quick Fix…", key.apply("mod-period"))
                .containsEntry("Show Incoming Calls", key.apply("mod-k mod-h"))
                .containsEntry("Add to Agent Thread", key.apply("mod-shift-period"))
                .containsEntry("Copy and Trim", "").containsEntry("Show Outgoing Calls", "")
                .containsEntry("Copy Permalink to Line", "").containsEntry("View File History", "")
                .containsEntry("Show Commit for Line", "").containsEntry("Compare with HEAD", "");
    }

    /** Zed's keys are in place: the ones the menu shows, the sequences, and what Lotuspad has that Zed lacks. */
    @Example
    void zedsKeysAreInPlaceAndNothingConflicts() {
        var keys = PadCommands.KEYS;
        assertThat(keys.first(Keymap.Context.APP, Command.Id.of("file.rename"))).map(Object::toString).contains("shift-f2");
        assertThat(keys.first(Keymap.Context.APP, Command.Id.of("code.rename-symbol"))).map(Object::toString).contains("f2");
        assertThat(keys.first(Keymap.Context.APP, Command.Id.of("agent.stop"))).map(Object::toString).contains("mod-alt-period");
        assertThat(keys.first(Keymap.Context.APP, Command.Id.of("code.quick-fix"))).map(Object::toString).contains("mod-period");
        assertThat(keys.first(Keymap.Context.APP, Command.Id.of("code.references"))).map(Object::toString)
                .contains("alt-shift-f12");
        assertThat(keys.shown(Keymap.Context.APP, Command.Id.of("file.reveal"))).map(Object::toString).contains("mod-k r");
        assertThat(keys.bindings()).anyMatch(b -> b.command().value().equals("code.incoming-calls")
                && b.keys().strokes().size() == 2);
        for (var p : Platform.values()) {
            assertThat(PadCommands.keys(p).conflicts(p)).as("%s", p).isEmpty();
            assertThat(PadCommands.REGISTRY.problems(PadCommands.keys(p), PadCommands.MENU_BAR, p)).as("%s", p).isEmpty();
        }
    }
}
