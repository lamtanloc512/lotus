package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The editor's language features, headless, with a scripted server. */
class CodeTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("code").toRealPath();
        Files.writeString(root.resolve("main.py"), "import os\nos.\n");
        Files.writeString(root.resolve("lib.py"), "def greet():\n    pass\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** Answers like a Python server; records what it was sent. */
    final class Scripted implements LanguagePort {
        final List<String> log = new ArrayList<>();
        /** What implementation and type definition answer; {@code failing} makes every answer fail. */
        List<Lsp.Location> implementations = List.of();
        List<Lsp.Location> types = List.of();
        /** What signature help answers. */
        Optional<Lsp.Signature> signature = Optional.empty();
        /** Where the symbol at the caret is used in the file. */
        List<Lsp.Span> highlights = List.of();
        /** How many times the other uses were asked for. */
        int highlightsAsked;
        boolean failing;
        /** Definition finds nothing: the name is a stranger to the server. */
        boolean undefined;
        /** What definition answers instead of the one place in lib.py, given the file asked in. */
        java.util.function.Function<Path, List<Lsp.Location>> defined;

        @Override
        public Optional<String> language(Path file) {
            return file.toString().endsWith(".py") ? Optional.of("python") : Optional.empty();
        }

        @Override
        public void open(Path r, Path file, String text, long seq) {
            log.add("open " + file.getFileName());
        }

        @Override
        public void change(Path r, Path file, lotus.api.Rope text, long seq) {
            log.add("change " + text.length());
            order.add("change " + text.length());
        }

        /** What the server was sent, in the order it was sent: texts, commands, files changed on disk. */
        final List<String> order = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public void changedOnDisk(List<Path> files) {
            order.add("disk " + files.stream().map(f -> f.getFileName().toString()).sorted().toList());
        }

        @Override
        public void save(Path file, long seq) {
            log.add("save");
        }

        @Override
        public void close(Path file, long seq) {
            log.add("close");
        }

        @Override
        public List<Lsp.Completion> complete(Path file, Lsp.Pos at) {
            return List.of(item("path"), item("pathsep"), item("getcwd"));
        }

        private Lsp.Completion item(String name) {
            return new Lsp.Completion(name, "module", name, Lsp.Kind.MODULE, Optional.empty(), name);
        }

        /** The labels of the completions resolved, in order. */
        final List<String> resolves = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public Lsp.Completion resolve(Path file, Lsp.Completion c) {
            resolves.add(c.label());
            var importing = new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "import " + c.label() + "\n");
            return Lsp.resolved(c, new Lsp.Completion(c.label(), "module os." + c.label(), c.insert(), c.kind(),
                    Optional.empty(), c.sort(), List.of(importing), "The **" + c.label() + "** module.", 0));
        }

        /** What hover answers. */
        String hoverText = "```python\n(module) os\n```";

        /** Where hover was asked, as {@code line:character}. */
        final List<String> hovers = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public Optional<String> hover(Path file, Lsp.Pos at) {
            hovers.add(at.line() + ":" + at.character());
            return Optional.of(hoverText);
        }

        /** Where definition was asked, as {@code file line:character}. */
        final List<String> definitions = new ArrayList<>();

        @Override
        public List<Lsp.Location> definition(Path file, Lsp.Pos at) throws IOException {
            definitions.add(file.getFileName() + " " + at.line() + ":" + at.character());
            if (failing) {
                throw new IOException("server gone");
            }
            if (undefined) {
                return List.of();
            }
            if (defined != null) {
                return defined.apply(file);
            }
            return List.of(new Lsp.Location(root.resolve("lib.py"),
                    new Lsp.Span(new Lsp.Pos(0, 4), new Lsp.Pos(0, 9))));
        }

        @Override
        public List<Lsp.Location> implementation(Path file, Lsp.Pos at) throws IOException {
            if (failing) {
                throw new IOException("server gone");
            }
            return implementations;
        }

        @Override
        public List<Lsp.Location> typeDefinition(Path file, Lsp.Pos at) throws IOException {
            if (failing) {
                throw new IOException("server gone");
            }
            return types;
        }

        @Override
        public Optional<Lsp.Signature> signature(Path file, Lsp.Pos at) throws IOException {
            if (failing) {
                throw new IOException("server gone");
            }
            return signature;
        }

        @Override
        public List<Lsp.Span> highlights(Path file, Lsp.Pos at) throws IOException {
            highlightsAsked++;
            if (failing) {
                throw new IOException("server gone");
            }
            return highlights;
        }

        @Override
        public List<Lsp.Location> references(Path file, Lsp.Pos at) {
            return List.of(new Lsp.Location(root.resolve("lib.py"), new Lsp.Span(new Lsp.Pos(0, 4), new Lsp.Pos(0, 9))),
                    new Lsp.Location(file, new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 2))));
        }

        @Override
        public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
            return List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), formatted));
        }

        /** The text the formatter inserts at the start. */
        String formatted = "# formatted\n";

        /** What rename's check, rename, the code actions, resolving and a command answer; every request is logged. */
        Lsp.Preparation preparation = new Lsp.Unprepared();
        Lsp.WorkspaceEdit renaming = Lsp.WorkspaceEdit.EMPTY;
        List<Lsp.Action> actions = List.of();
        Lsp.Action resolution;
        final List<String> asks = new ArrayList<>();

        private static String at(Lsp.Pos p) {
            return p.line() + ":" + p.character();
        }

        @Override
        public Lsp.Preparation prepareRename(Path file, Lsp.Pos at) throws IOException {
            asks.add("prepare " + file.getFileName() + " " + at(at));
            if (failing) {
                throw new IOException("server gone");
            }
            return preparation;
        }

        @Override
        public Lsp.WorkspaceEdit rename(Path file, Lsp.Pos at, String newName) throws IOException {
            asks.add("rename " + file.getFileName() + " " + at(at) + " " + newName);
            if (renamingFails) {
                throw new IOException("cannot rename that");
            }
            return renaming;
        }

        boolean renamingFails;

        @Override
        public List<Lsp.Action> codeActions(Path file, Lsp.Span range, List<Lsp.Diagnostic> problems) throws IOException {
            asks.add("actions " + file.getFileName() + " " + at(range.start()) + "-" + at(range.end()) + " problems="
                    + problems.size());
            if (failing) {
                throw new IOException("server gone");
            }
            return actions;
        }

        @Override
        public Lsp.Action resolve(Path file, Lsp.Action action) {
            asks.add("resolve " + action.ref());
            return resolution == null ? action : resolution;
        }

        @Override
        public void execute(Path file, Lsp.Action action) {
            asks.add("execute " + action.ref());
            order.add("execute");
        }

        @Override
        public void events(Consumer<Lsp.Event> emit) {
        }
    }

    /** A desktop that only remembers which addresses were sent to the browser. */
    static final class Browser implements Pad.Shell {
        final List<String> browsed = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public void reveal(Path file) {
        }

        @Override
        public void trash(Path file) {
        }

        final List<String> copied = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public void copy(String text) {
            copied.add(text);
        }

        @Override
        public void browse(String uri) {
            browsed.add(uri);
        }
    }

    private Pad.Env env(Scripted port) {
        return env(port, Pad.Shell.NONE);
    }

    private Pad.Env env(Scripted port, Pad.Shell shell) {
        return new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                shell, List::of, port);
    }

    private Headless<Pad.Model, Pad.Msg> pad(Scripted port) {
        return pad(port, Pad.Shell.NONE);
    }

    private Headless<Pad.Model, Pad.Msg> pad(Scripted port, Pad.Shell shell) {
        var env = env(port, shell);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    @Example
    void documentsReachTheServer() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("cmd-down").type("x").frame().settle();
        app.key("mod-s").settle();
        app.key("mod-w").settle();
        assertThat(port.log).containsExactly("open main.py", "change 15", "save", "close");
    }

    @Example
    void typingAfterADotOffersCompletionsThatTheKeysChoose() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key("end").type("p").frame().settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Completions.class);
        assertThat(app.dump()).contains("text \"path\"").contains("text \"pathsep\"").doesNotContain("text \"getcwd\"");
        app.key("down").frame().key("enter").frame().settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.pathsep\n");
        assertThat(app.state().code().popup()).isEmpty();
        app.type(" ").frame().settle(); // a space asks for nothing
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void problemsAreUnderlinedListedAndShownOnHover() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        var file = root.resolve("main.py");
        var problem = new Lsp.Diagnostic(new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 2)), Lsp.Severity.ERROR,
                "\"os.\" is incomplete", "Pyright");
        app.send(new Code.Event(new Lsp.Diagnostics(file, List.of(problem)))).settle();
        var view = app.overlay().editors().values().iterator().next();
        assertThat(view.squiggles()).hasSize(1);
        app.send(new Code.ShowProblems()).settle();
        assertThat(app.dump()).contains("1 error in 1 file").contains("is incomplete");
        app.send(new Pad.Show(app.state().docs().indexOf(app.state().docs().stream()
                .filter(t -> t.name().equals("main.py")).findFirst().orElseThrow()))).settle();
        app.send(new Code.Hovered(10, new lotus.api.Anchor(100, 100, 1200, 800, 0, 20))).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class);
        assertThat(app.dump()).contains("is incomplete").contains("(module) os");
        app.send(new Code.Hovered(-1, new lotus.api.Anchor(0, 0, 1200, 800))).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class); // the pointer left: a moment's grace
        app.advance(Code.HOVER_GRACE.plusMillis(1)).settle();
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void goToDefinitionOpensTheFileAtThePlace() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key("f12").settle();
        var d = app.state().doc().orElseThrow();
        assertThat(d.name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(4, 9));
    }

    /** Implementation and type definition go where the server says, and Go Back comes back from them. */
    @Example
    void implementationAndTypeDefinitionGoToTheirPlace() {
        var port = new Scripted();
        port.implementations = List.of(new Lsp.Location(root.resolve("lib.py"),
                new Lsp.Span(new Lsp.Pos(1, 4), new Lsp.Pos(1, 8))));
        port.types = List.of(new Lsp.Location(root.resolve("lib.py"),
                new Lsp.Span(new Lsp.Pos(0, 4), new Lsp.Pos(0, 9))));
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.implementation")).settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(17, 21));
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
        app.key(TestKeys.of("code.type-definition")).settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(4, 9));
    }

    /** No answer says so, as Go to Definition does; a failing server says what failed, and nothing moves. */
    @Example
    void aMissingOrFailingAnswerIsSaidNotFollowed() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.implementation")).settle();
        assertThat(app.dump()).contains("No implementation found");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
        port.failing = true;
        app.key(TestKeys.of("code.type-definition")).settle();
        assertThat(app.dump()).contains("Go to type definition failed").contains("server gone");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
    }

    /** A call's signature opens when its bracket or comma is typed, closes on Escape and when the caret leaves the line. */
    @Example
    void signatureHelpOpensInACallAndCloses() {
        var port = new Scripted();
        port.signature = Optional.of(new Lsp.Signature("pathsep(sep: str) -> str", "Joins the paths."));
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key("end").type("(").frame().settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Signature.class);
        assertThat(app.dump()).contains("text \"pathsep(sep: str) -> str\"").contains("Joins the paths.");
        app.key("escape").settle();
        assertThat(app.state().code().popup()).isEmpty();
        app.key(TestKeys.of("code.signature")).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Signature.class);
        app.key("up").settle();
        assertThat(app.state().code().popup()).isEmpty();
    }

    /** Typing the call's closing bracket closes the card, whether it went in as a character or stepped over the one auto-close added. */
    @Example
    void typingTheClosingBracketClosesSignatureHelpWithAutoCloseOnAndOff() {
        for (boolean autoClose : new boolean[] {true, false}) {
            var port = new Scripted();
            port.signature = Optional.of(new Lsp.Signature("pathsep(sep: str) -> str", "Joins the paths."));
            var app = pad(port).doubleClick("main.py").settle();
            if (!autoClose) {
                app.key("mod-comma").settle().send(new Settings.ToggleAutoClose()).settle().key("escape").settle();
            }
            assertThat(app.state().prefs().autoClose()).isEqualTo(autoClose);
            app.key("down").key("end").type("(").frame().settle();
            assertThat(app.state().doc().orElseThrow().text().toString()).as("auto " + autoClose)
                    .isEqualTo(autoClose ? "import os\nos.()\n" : "import os\nos.(\n");
            assertThat(app.state().code().popup()).as("open, auto " + autoClose)
                    .containsInstanceOf(Code.Signature.class);
            app.type(")").frame().settle();
            assertThat(app.state().code().popup()).as("closed, auto " + autoClose).isEmpty();
        }
    }

    /**
     * A server with no signature closes the card; a failing one closes it quietly after a bracket, and says so when
     * the user asked with the key, as Go to Definition does.
     */
    @Example
    void signatureHelpClosesWhenTheServerHasNoneAndSaysWhenItFails() {
        var port = new Scripted();
        port.signature = Optional.of(new Lsp.Signature("f(a)", ""));
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key("end").type("(").frame().settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Signature.class);
        port.signature = Optional.empty();
        app.type(",").frame().settle();
        assertThat(app.state().code().popup()).isEmpty();
        port.signature = Optional.of(new Lsp.Signature("f(a)", ""));
        port.failing = true;
        app.type(",").frame().settle();
        assertThat(app.state().code().popup()).isEmpty();
        assertThat(app.dump()).doesNotContain("Signature help failed");
        app.key(TestKeys.of("code.signature")).settle();
        assertThat(app.dump()).contains("Signature help failed").contains("server gone");
        assertThat(app.state().code().popup()).isEmpty();
    }

    /** A signature answer for a text or caret the user has moved past changes nothing; a list of completions wins. */
    @Example
    void aStaleSignatureIsDroppedAndCompletionsWin() {
        var port = new Scripted();
        port.signature = Optional.of(new Lsp.Signature("f(a)", ""));
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key("end").type("(").frame().settle();
        var before = app.state().code().popup();
        var doc = app.state().doc().orElseThrow();
        app.send(new Code.Signed(doc.id(), lotus.api.Rope.of("import os\nos.\n"), doc.caret().index(), true,
                lotus.api.Result.ok(Optional.of(new Lsp.Signature("other", ""))))).settle();
        assertThat(app.state().code().popup()).isEqualTo(before);
        app.type("p").frame().settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Completions.class);
        var now = app.state().doc().orElseThrow();
        app.send(new Code.Signed(now.id(), now.text(), now.caret().index(), true,
                lotus.api.Result.ok(Optional.of(new Lsp.Signature("other", ""))))).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Completions.class);
    }

    /** The other uses of the symbol at the caret are marked once the caret rests on it. */
    @Example
    void theOtherUsesOfTheSymbolAreMarked() {
        var port = new Scripted();
        port.highlights = List.of(new Lsp.Span(new Lsp.Pos(0, 7), new Lsp.Pos(0, 9)),
                new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 2)));
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").settle();
        assertThat(app.state().code().highlights()).isEmpty(); // not before the caret has rested
        app.advance(Code.HIGHLIGHT_REST).settle();
        assertThat(app.state().code().highlights().orElseThrow().ranges())
                .containsExactly(new lotus.api.TextRange(7, 9), new lotus.api.TextRange(10, 12));
        assertThat(app.overlay().editors().values().iterator().next().marks()).hasSize(2);
    }

    /** A caret that keeps moving asks the servers once, when it rests. */
    @Example
    void aMovingCaretAsksForTheOtherUsesOnlyWhenItRests() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.advance(Code.HIGHLIGHT_REST).settle();
        int asked = port.highlightsAsked;
        app.key("down").settle();
        app.key("right").settle();
        app.key("right").settle();
        assertThat(port.highlightsAsked).isEqualTo(asked);
        app.advance(Code.HIGHLIGHT_REST).settle();
        assertThat(port.highlightsAsked).isEqualTo(asked + 1);
    }

    /** An answer for text or a caret the user has moved past is dropped; a failing one clears the marks quietly. */
    @Example
    void aStaleHighlightIsDroppedAndAFailingOneClearsTheMarksQuietly() {
        var port = new Scripted();
        port.highlights = List.of(new Lsp.Span(new Lsp.Pos(0, 7), new Lsp.Pos(0, 9)));
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").settle();
        app.advance(Code.HIGHLIGHT_REST).settle();
        var before = app.state().code().highlights();
        var doc = app.state().doc().orElseThrow();
        var late = List.of(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 1)));
        app.send(new Code.Highlighted(doc.id(), lotus.api.Rope.of("import os\nos.x\n"), doc.caret().index(),
                lotus.api.Result.ok(late))).settle();
        app.send(new Code.Highlighted(doc.id(), doc.text(), doc.caret().index() + 1,
                lotus.api.Result.ok(late))).settle();
        assertThat(before).isPresent();
        assertThat(app.state().code().highlights()).isEqualTo(before);
        port.failing = true;
        app.key("up").settle();
        app.advance(Code.HIGHLIGHT_REST).settle();
        assertThat(app.state().code().highlights()).isEmpty();
        assertThat(app.dump()).doesNotContain("failed").doesNotContain("server gone");
    }

    /** While the Find panel is open its marks are the only ones drawn. */
    @Example
    void findsMarksWinOverTheOtherUses() {
        var port = new Scripted();
        port.highlights = List.of(new Lsp.Span(new Lsp.Pos(0, 7), new Lsp.Pos(0, 9)));
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").settle();
        app.advance(Code.HIGHLIGHT_REST).settle();
        assertThat(app.overlay().editors().values().iterator().next().marks()).hasSize(1);
        app.key("mod-f").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.FIND);
        assertThat(app.overlay().editors().values().iterator().next().marks()).isEmpty();
    }

    @Example
    void formattingAppliesTheServersEdits() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.format")).settle();
        assertThat(app.state().doc().orElseThrow().text()).startsWith("# formatted\nimport os");
    }

    /** References open a results tab of excerpts; following one goes there, and Go Back comes back. */
    @Example
    void referencesListPlacesAndBackComesBack() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.references")).settle();
        assertThat(app.state().panel()).isNotEqualTo(Pad.Panel.REFERENCES);
        assertThat(app.state().tab().orElseThrow()).isInstanceOf(Pad.Results.class);
        assertThat(app.dump()).contains("def greet():").contains("os.").contains("2 references in 2 files");
        var results = References.newest(app.state()).orElseThrow();
        assertThat(results.view().groups().getFirst().file().getFileName().toString()).as("this file first").isEqualTo("main.py");
        app.send(new References.Select(results.id(), results.view().groups().get(1).hits().getFirst(), References.How.OPEN)).settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
        app.key("ctrl-shift-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
    }

    // ---- rename ---------------------------------------------------------------------------------

    private static Lsp.Span span(int l1, int c1, int l2, int c2) {
        return new Lsp.Span(new Lsp.Pos(l1, c1), new Lsp.Pos(l2, c2));
    }

    private static Lsp.Edit edit(int l1, int c1, int l2, int c2, String text) {
        return new Lsp.Edit(span(l1, c1, l2, c2), text);
    }

    /** The edit that renames {@code os} in main.py and {@code greet} in lib.py, which is not open. */
    private Lsp.WorkspaceEdit osAndGreet() {
        return new Lsp.WorkspaceEdit(java.util.Map.of(
                root.resolve("main.py"), List.of(edit(0, 7, 0, 9, "sys"), edit(1, 0, 1, 2, "sys")),
                root.resolve("lib.py"), List.of(edit(0, 4, 0, 9, "hello"))), List.of());
    }

    private String disk(String file) throws IOException {
        return Files.readString(root.resolve(file));
    }

    /** The key opens the bar on the word at the caret; Enter asks the server and applies its edits everywhere. */
    @Example
    void renameChangesOpenDocumentsInMemoryAndOtherFilesOnDisk() throws IOException {
        var port = new Scripted();
        port.renaming = osAndGreet();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key(TestKeys.of("code.rename-symbol")).settle();
        assertThat(port.asks).containsExactly("prepare main.py 1:0");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.RENAME_SYMBOL);
        assertThat(app.state().query()).isEqualTo("os");
        assertThat(app.dump()).contains("Rename os to");
        app.send(new Code.RenameText("sys")).key("enter").settle();
        assertThat(port.asks).containsExactly("prepare main.py 1:0", "rename main.py 1:0 sys");
        var d = app.state().doc().orElseThrow();
        assertThat(d.text().toString()).isEqualTo("import sys\nsys.\n");
        assertThat(d.dirty()).isTrue(); // edited in memory, not saved
        assertThat(disk("main.py")).isEqualTo("import os\nos.\n");
        assertThat(disk("lib.py")).isEqualTo("def hello():\n    pass\n");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.dump()).contains("Rename: 3 places in 2 files");
        assertThat(app.state().notice()).isEmpty();
    }

    /** The bar opens with the old name selected, so typing replaces it; Enter in the field renames. */
    @Example
    void theRenameBarOpensWithTheNameSelected() {
        var port = new Scripted();
        port.renaming = osAndGreet();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key(TestKeys.of("code.rename-symbol")).settle();
        assertThat(app.state().query()).isEqualTo("os");
        app.type("sys").frame().settle();
        assertThat(app.state().query()).isEqualTo("sys");
        app.key("enter").settle();
        assertThat(port.asks).containsExactly("prepare main.py 1:0", "rename main.py 1:0 sys");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    }

    /** What the caret and the undo history do when a rename changes the shown document. */
    @Example
    void renameKeepsTheCaretInItsWordAndUndoRestoresTheTextInOneStep() {
        var port = new Scripted();
        port.renaming = osAndGreet();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key("end").key("left").settle();
        int before = app.state().doc().orElseThrow().caret().index();
        assertThat(before).isEqualTo(12); // the end of "os", before the dot
        app.key(TestKeys.of("code.rename-symbol")).settle();
        app.send(new Code.RenameText("sys")).key("enter").settle();
        var d = app.state().doc().orElseThrow();
        assertThat(d.text().toString()).isEqualTo("import sys\nsys.\n");
        assertThat(d.caret().index()).isEqualTo(14); // still before the dot
        app.key("mod-z").settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.\n");
        app.key("mod-shift-z").settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import sys\nsys.\n");
    }

    /** The server's own check names the place and the word; it may also say the place cannot be renamed. */
    @Example
    void renameTakesTheNameFromTheServersCheckAndSaysWhenThereIsNone() {
        var port = new Scripted();
        port.preparation = new Lsp.Renamable(span(1, 0, 1, 2), "");
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key(TestKeys.of("code.rename-symbol")).settle();
        assertThat(app.state().query()).isEqualTo("os"); // the text of the span
        app.key("escape").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(port.asks).containsExactly("prepare main.py 1:0");
        port.preparation = new Lsp.Renamable(span(1, 0, 1, 2), "operating system");
        app.key(TestKeys.of("code.rename-symbol")).settle();
        assertThat(app.state().query()).isEqualTo("operating system");
        app.key("escape").settle();
        port.preparation = new Lsp.Unrenamable();
        app.key(TestKeys.of("code.rename-symbol")).settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.dump()).contains("Nothing to rename here");
    }

    /** An empty or unchanged name closes the bar and asks nothing; no word at the caret opens no bar. */
    @Example
    void renameWithNoNewNameJustCloses() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key(TestKeys.of("code.rename-symbol")).settle();
        app.key("enter").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        app.key(TestKeys.of("code.rename-symbol")).settle();
        app.send(new Code.RenameText("  ")).key("enter").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(port.asks).containsExactly("prepare main.py 1:0", "prepare main.py 1:0");
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.\n");
        app.key("down").key(TestKeys.of("code.rename-symbol")).settle(); // the caret is on an empty line
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.dump()).contains("Nothing to rename here");
    }

    /** While the request is out, the status bar says so. */
    @Example
    void renameSaysItIsWorkingAndAFailingServerSaysWhatFailed() {
        var port = new Scripted();
        port.renamingFails = true;
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key(TestKeys.of("code.rename-symbol")).settle();
        app.send(new Code.RenameText("sys")).settle();
        var asking = Pad.update(app.state(), new Code.RenameConfirm(), env(port));
        assertThat(asking.state().notice()).isEqualTo("Renaming os to sys\u2026");
        app.key("enter").settle();
        assertThat(app.state().notice()).isEmpty();
        assertThat(app.dump()).contains("Rename failed").contains("cannot rename that");
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.\n");
        port.failing = true;
        app.key(TestKeys.of("code.rename-symbol")).settle();
        assertThat(app.dump()).contains("server gone");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    }

    /** A text that changed since the bar opened gets no rename; an edit made for older texts changes nothing. */
    @Example
    void aRenameForTextThatChangedChangesNothing() throws IOException {
        var port = new Scripted();
        port.renaming = osAndGreet();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key(TestKeys.of("code.rename-symbol")).settle();
        app.send(Pad.Edit.of("import os\nos.x\n")).settle();
        app.send(new Code.RenameText("sys")).key("enter").settle();
        assertThat(port.asks).containsExactly("prepare main.py 1:0");
        assertThat(app.dump()).contains("Rename cancelled");

        var main = root.resolve("main.py");
        var olderTexts = java.util.Map.of(main, "import os\nos.\n");
        app.send(new Code.Edited("Rename", olderTexts, lotus.api.Result.ok(osAndGreet()), Optional.empty())).settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.x\n");
        assertThat(disk("lib.py")).isEqualTo("def greet():\n    pass\n");
        assertThat(app.dump()).contains("Rename dropped").contains("main.py changed").contains("Try again");
        // a file that was not open when asked and is now (or the reverse) is stale too
        app.send(new Code.Edited("Rename", java.util.Map.of(), lotus.api.Result.ok(osAndGreet()), Optional.empty())).settle();
        assertThat(disk("lib.py")).isEqualTo("def greet():\n    pass\n");
    }

    /** An edit that creates files, or touches the same text twice, is refused whole, and says why. */
    @Example
    void aRefusedEditChangesNothingAndSaysWhy() throws IOException {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        var main = root.resolve("main.py");
        var asked = java.util.Map.of(main, "import os\nos.\n");
        var withCreate = new Lsp.WorkspaceEdit(java.util.Map.of(root.resolve("lib.py"), List.of(edit(0, 4, 0, 9, "x"))),
                List.of("create new.py"));
        app.send(new Code.Edited("Rename", asked, lotus.api.Result.ok(withCreate), Optional.empty())).settle();
        assertThat(app.dump()).contains("Rename refused").contains("create new.py").contains("nothing was changed");
        assertThat(disk("lib.py")).isEqualTo("def greet():\n    pass\n");
        var twice = Lsp.WorkspaceEdit.of(main, List.of(edit(0, 7, 0, 9, "a"), edit(0, 8, 1, 0, "b")));
        app.send(new Code.Edited("Quick fix", asked, lotus.api.Result.ok(twice), Optional.empty())).settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.\n");
        assertThat(app.dump()).contains("Quick fix refused").contains("same text of main.py twice");
    }

    /** One file that cannot be changed does not stop the others, and the notification names it. */
    @Example
    void aFileThatCannotBeChangedIsNamedAndTheOthersStillChange() throws IOException {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        var main = root.resolve("main.py");
        var edit = new Lsp.WorkspaceEdit(java.util.Map.of(main, List.of(edit(1, 0, 1, 2, "sys")),
                root.resolve("lib.py"), List.of(edit(0, 4, 0, 9, "hello")),
                root.resolve("gone.py"), List.of(edit(0, 0, 0, 0, "x"))), List.of());
        app.send(new Code.Edited("Rename", java.util.Map.of(main, "import os\nos.\n"), lotus.api.Result.ok(edit),
                Optional.empty())).settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nsys.\n");
        assertThat(disk("lib.py")).isEqualTo("def hello():\n    pass\n");
        assertThat(Files.exists(root.resolve("gone.py"))).isFalse();
        assertThat(app.dump()).contains("Rename: 2 places in 2 files").contains("Could not change gone.py");
        var allGone = Lsp.WorkspaceEdit.of(root.resolve("gone.py"), List.of(edit(0, 0, 0, 0, "x")));
        app.send(new Code.Edited("Rename", java.util.Map.of(), lotus.api.Result.ok(allGone), Optional.empty())).settle();
        assertThat(app.dump()).contains("Rename failed");
    }

    // ---- files that are not open: the bytes on disk -----------------------------------------------

    private byte[] bytesOf(String file) throws IOException {
        return Files.readAllBytes(root.resolve(file));
    }

    private static byte[] utf8(String s) {
        return s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Applies {@code edit} to files that are not open, as a server's answer. */
    private Headless<Pad.Model, Pad.Msg> change(Headless<Pad.Model, Pad.Msg> app, Lsp.WorkspaceEdit edit) {
        return app.send(new Code.Edited("Rename", java.util.Map.of(), lotus.api.Result.ok(edit), Optional.empty())).settle();
    }

    /** A server that read a CRLF file itself answers with CRLF in its new text; the file keeps one CR per line end. */
    @Example
    void aClosedFileWithCrlfGetsExactlyTheServersText() throws IOException {
        Files.write(root.resolve("A.java"), utf8("package p;\r\n\r\nclass A {}\r\n"));
        var app = pad(new Scripted());
        change(app, Lsp.WorkspaceEdit.of(root.resolve("A.java"), List.of(edit(1, 0, 1, 0, "import java.util.List;\r\n"))));
        assertThat(bytesOf("A.java")).isEqualTo(utf8("package p;\r\nimport java.util.List;\r\n\r\nclass A {}\r\n"));
    }

    /** Nothing outside the edited ranges changes: not the line ends of a file that mixes them. */
    @Example
    void aClosedFileWithMixedLineEndsKeepsEveryOneOfThemExceptInTheEditedRanges() throws IOException {
        Files.write(root.resolve("M.txt"), utf8("a\r\nFoo\nFoo\rend\nlast"));
        var app = pad(new Scripted());
        change(app, Lsp.WorkspaceEdit.of(root.resolve("M.txt"), List.of(edit(1, 0, 1, 3, "Bar"), edit(2, 0, 2, 3, "Bar"))));
        assertThat(bytesOf("M.txt")).isEqualTo(utf8("a\r\nBar\nBar\rend\nlast"));
    }

    /** Servers drop the mark when they read a file: their columns on the first line do not count it. */
    @Example
    void aClosedFileKeepsItsByteOrderMarkAndTheServersColumnsDoNotCountIt() throws IOException {
        Files.write(root.resolve("a.ts"), utf8("\uFEFFimport { Foo } from \"./foo\";\nFoo;\n"));
        var app = pad(new Scripted());
        change(app, Lsp.WorkspaceEdit.of(root.resolve("a.ts"), List.of(edit(0, 9, 0, 12, "Bar"), edit(1, 0, 1, 3, "Bar"))));
        assertThat(bytesOf("a.ts")).isEqualTo(utf8("\uFEFFimport { Bar } from \"./foo\";\nBar;\n"));
        assertThat(bytesOf("a.ts")[0]).isEqualTo((byte) 0xEF);
        change(app, Lsp.WorkspaceEdit.of(root.resolve("a.ts"), List.of(edit(0, 0, 0, 0, "// x\n"))));
        assertThat(bytesOf("a.ts")).startsWith(utf8("\uFEFF// x\nimport"));
    }

    /** Text that is not UTF-8 is not guessed at: the file is named, and left exactly as it was. */
    @Example
    void aClosedFileThatIsNotUtf8IsNamedAndLeftAlone() throws IOException {
        var bytes = new byte[] {'a', (byte) 0xC3, 0x28, '\n'};
        Files.write(root.resolve("bad.txt"), bytes);
        var app = pad(new Scripted());
        change(app, Lsp.WorkspaceEdit.of(root.resolve("bad.txt"), List.of(edit(0, 0, 0, 0, "x"))));
        assertThat(bytesOf("bad.txt")).isEqualTo(bytes);
        assertThat(app.dump()).contains("Could not change bad.txt").contains("not valid UTF-8");
    }

    /** An open document is text with plain line ends: CRLF and a lone CR in an edit's new text become one LF. */
    @Example
    void anOpenDocumentGetsLfOnlyWhateverLineEndsTheServersTextHas() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        var main = root.resolve("main.py");
        app.send(new Code.Edited("Quick fix", java.util.Map.of(main, "import os\nos.\n"), lotus.api.Result.ok(
                Lsp.WorkspaceEdit.of(main, List.of(edit(0, 0, 0, 0, "import re\r\nimport io\rimport sys\r\n")))),
                Optional.empty())).settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import re\nimport io\nimport sys\nimport os\nos.\n");
    }

    @Example
    void formattingAnOpenDocumentGetsLfOnlyToo() {
        var port = new Scripted();
        port.formatted = "# a\r\n# b\r# c\n";
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.format")).settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("# a\n# b\n# c\nimport os\nos.\n");
    }

    // ---- order and company of what is sent -------------------------------------------------------

    /** The command of an action goes out after the server has the text the action's edit made. */
    @Example
    void anActionsCommandIsSentAfterTheServerHasTheEditedText() {
        var port = new Scripted();
        port.actions = List.of(action(1, "Fix and run", "quickfix", sysImport(), true));
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.key("enter").settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import sys\nimport os\nos.\n");
        assertThat(port.order).contains("execute");
        assertThat(port.order.subList(0, port.order.indexOf("execute"))).contains("change 25");
    }

    /** A command with no edit goes out too, after the text of the file it was asked in. */
    @Example
    void aCommandAloneIsSentAfterTheTextsAreSent() {
        var port = new Scripted();
        port.actions = List.of(action(1, "Just run", "", null, true));
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.key("enter").settle();
        assertThat(port.order).containsExactly("change 14", "execute"); // the file's text as it is, then the command
    }

    /** The servers hear of every file the edit wrote on disk, and only of those. */
    @Example
    void serversAreToldOfTheFilesWrittenOnDisk() {
        var port = new Scripted();
        port.renaming = osAndGreet();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key(TestKeys.of("code.rename-symbol")).settle();
        app.send(new Code.RenameText("sys")).key("enter").settle();
        assertThat(port.order).contains("disk [lib.py]");
        assertThat(port.order.stream().filter(o -> o.startsWith("disk"))).hasSize(1);
    }

    /** Applies to files on disk run one at a time: while one holds the lock, another does not start. */
    @Example
    void changesToFilesOnDiskRunOneAtATime() throws Exception {
        var file = root.resolve("lib.py");
        var edits = java.util.Map.of(file, List.of(edit(0, 0, 0, 0, "x")));
        Code.DISK.lock();
        var second = Thread.ofVirtual().start(() -> Code.writeFiles(root, edits, new Scripted()));
        try {
            second.join(500);
            assertThat(second.isAlive()).isTrue();
            assertThat(disk("lib.py")).isEqualTo("def greet():\n    pass\n");
        } finally {
            Code.DISK.unlock();
        }
        second.join(5000);
        assertThat(disk("lib.py")).isEqualTo("xdef greet():\n    pass\n");
    }

    /** A server's own edit is for the text it last had: typing since, not yet sent, drops it with a word. */
    @Example
    void aServersOwnEditForTextTheUserTypedOverIsDropped() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        var main = root.resolve("main.py");
        app.send(Pad.Edit.of("import os\nos.x\n")).settle();
        app.send(new Code.Event(new Lsp.ApplyEdit("Organize imports", sysImport(), java.util.Map.of(main, "import os\nos.\n"))))
                .settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.x\n");
        assertThat(app.dump()).contains("Organize imports dropped").contains("main.py changed");
        app.send(new Code.Event(new Lsp.ApplyEdit("Organize imports", sysImport(), java.util.Map.of(main, "import os\nos.x\n"))))
                .settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import sys\nimport os\nos.x\n");
    }

    /** An empty edit changes nothing and says so. */
    @Example
    void anEmptyEditChangesNothing() throws IOException {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        var before = app.state().doc().orElseThrow().text();
        app.send(new Code.Edited("Rename", java.util.Map.of(), lotus.api.Result.ok(Lsp.WorkspaceEdit.EMPTY),
                Optional.empty())).settle();
        assertThat(app.state().doc().orElseThrow().text()).isEqualTo(before);
        assertThat(app.dump()).contains("Rename: nothing to change");
    }

    /** The right-click menu offers both, with their keys. */
    @Example
    void theTextMenuOffersRenameAndQuickFix() {
        var port = new Scripted();
        port.renaming = osAndGreet();
        var app = pad(port).doubleClick("main.py").settle();
        app.send(new Menus.ShowMenu(new Menus.Text(), new lotus.api.Anchor(300, 300, 1200, 800))).settle();
        assertThat(app.dump()).contains("Rename Symbol\u2026").contains("Quick Fix\u2026");
        app.press("Rename Symbol\u2026").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.RENAME_SYMBOL);
        assertThat(app.state().menu()).isEmpty();
    }

    // ---- code actions ---------------------------------------------------------------------------

    private static Lsp.Action action(long ref, String title, String kind, Lsp.WorkspaceEdit edit, boolean command) {
        return new Lsp.Action(title, kind, Optional.ofNullable(edit), command, ref);
    }

    private Lsp.WorkspaceEdit sysImport() {
        return Lsp.WorkspaceEdit.of(root.resolve("main.py"), List.of(edit(0, 0, 0, 0, "import sys\n")));
    }

    /** The key asks at the caret with the problems there; the list shows quick fixes first and takes the keys. */
    @Example
    void quickFixesAreAskedAtTheCaretWithItsProblemsAndListedQuickFixesFirst() {
        var port = new Scripted();
        port.actions = List.of(action(1, "Extract variable", "refactor.extract", sysImport(), false),
                action(2, "Import sys", "quickfix", sysImport(), false),
                action(3, "Remove os", "quickfix", sysImport(), false));
        var app = pad(port).doubleClick("main.py").settle();
        var problem = new Lsp.Diagnostic(span(1, 0, 1, 2), Lsp.Severity.ERROR, "\"os.\" is incomplete", "Pyright");
        var far = new Lsp.Diagnostic(span(0, 0, 0, 6), Lsp.Severity.WARNING, "elsewhere", "Pyright");
        app.send(new Code.Event(new Lsp.Diagnostics(root.resolve("main.py"), List.of(problem, far)))).settle();
        app.key("down").key(TestKeys.of("code.quick-fix")).settle();
        assertThat(port.asks).containsExactly("actions main.py 1:0-1:0 problems=1");
        var list = (Code.Actions) app.state().code().popup().orElseThrow();
        assertThat(list.all()).extracting(Lsp.Action::title).containsExactly("Import sys", "Remove os", "Extract variable");
        assertThat(app.dump()).contains("text \"Import sys\"").contains("text \"Extract variable\"");
        app.key("down").settle();
        assertThat(((Code.Actions) app.state().code().popup().orElseThrow()).selected()).isEqualTo(1);
        app.key("up").key("up").settle(); // wraps to the last
        assertThat(((Code.Actions) app.state().code().popup().orElseThrow()).selected()).isEqualTo(2);
        app.key("escape").settle();
        assertThat(app.state().code().popup()).isEmpty();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.\n");
    }

    /** Enter and a click run an action: its edit applies as a rename's does, with one notification. */
    @Example
    void anActionsEditAppliesOnEnterOrClick() {
        var port = new Scripted();
        port.actions = List.of(action(1, "Import sys", "quickfix", sysImport(), false),
                action(2, "Import re", "quickfix", Lsp.WorkspaceEdit.of(root.resolve("main.py"),
                        List.of(edit(0, 0, 0, 0, "import re\n"))), false));
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.key("enter").settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import sys\nimport os\nos.\n");
        assertThat(app.state().code().popup()).isEmpty();
        assertThat(app.dump()).contains("Import sys: 1 place in 1 file");
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.press("Import re").settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import re\nimport sys\nimport os\nos.\n");
    }

    /** The caret keeps its place in the text when an action inserts before it. */
    @Example
    void aSelectionIsSentAsTheRange() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key("shift-right").key("shift-right").key(TestKeys.of("code.quick-fix")).settle();
        assertThat(port.asks).containsExactly("actions main.py 1:0-1:2 problems=0");
        assertThat(app.dump()).contains("No quick fixes here");
        assertThat(app.state().code().popup()).isEmpty();
    }

    /** Edit then command; command alone; neither: resolved first, and nothing to do is said. */
    @Example
    void anActionRunsItsEditThenItsCommandOrIsResolvedFirst() {
        var port = new Scripted();
        port.actions = List.of(action(1, "Fix and run", "quickfix", sysImport(), true),
                action(2, "Just run", "", null, true), action(3, "Lazy", "refactor", null, false));
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.key("enter").settle();
        assertThat(app.state().doc().orElseThrow().text()).startsWith("import sys\n");
        assertThat(port.asks).containsExactly("actions main.py 0:0-0:0 problems=0", "execute 1");
        port.asks.clear();
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.key("down").key("enter").settle();
        assertThat(port.asks).containsExactly("actions main.py 0:0-0:0 problems=0", "execute 2");
        port.asks.clear();
        port.resolution = action(3, "Lazy", "refactor", Lsp.WorkspaceEdit.of(root.resolve("main.py"),
                List.of(edit(0, 0, 0, 0, "# lazy\n"))), false);
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.key("down").key("down").key("enter").settle();
        assertThat(port.asks).containsExactly("actions main.py 0:0-0:0 problems=0", "resolve 3");
        assertThat(app.state().doc().orElseThrow().text()).startsWith("# lazy\n");
        port.resolution = null; // the server cannot resolve it: nothing to do, said
        port.asks.clear();
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.key("down").key("down").key("enter").settle();
        assertThat(app.dump()).contains("The server offered nothing to do for it.");
    }

    /** A refused edit sends no command; a server's own applyEdit goes through the same path. */
    @Example
    void aRefusedEditSendsNoCommandAndAServersApplyEditIsApplied() {
        var port = new Scripted();
        var refused = new Lsp.WorkspaceEdit(java.util.Map.of(), List.of("delete lib.py"));
        port.actions = List.of(action(1, "Dangerous", "quickfix", refused, true));
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.key("enter").settle();
        assertThat(port.asks).containsExactly("actions main.py 0:0-0:0 problems=0");
        assertThat(app.dump()).contains("Dangerous refused").contains("delete lib.py");
        app.send(new Code.Event(new Lsp.ApplyEdit("Organize imports", sysImport()))).settle();
        assertThat(app.state().doc().orElseThrow().text()).startsWith("import sys\n");
        assertThat(app.dump()).contains("Organize imports: 1 place in 1 file");
    }

    /** A failing server says what failed; an answer for text that moved on is dropped; an old list's edit too. */
    @Example
    void aFailingOrStaleActionAnswerChangesNothing() {
        var port = new Scripted();
        port.failing = true;
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.quick-fix")).settle();
        assertThat(app.dump()).contains("Quick fix failed").contains("server gone");
        assertThat(app.state().code().popup()).isEmpty();
        var doc = app.state().doc().orElseThrow();
        var list = List.of(action(1, "Import sys", "quickfix", sysImport(), false));
        app.send(new Code.ActionsFound(doc.id(), lotus.api.Rope.of("other text"), doc.caret().index(), java.util.Map.of(),
                lotus.api.Result.ok(list))).settle();
        assertThat(app.state().code().popup()).isEmpty();
        app.send(new Code.ActionsFound(doc.id(), doc.text(), doc.caret().index(),
                java.util.Map.of(root.resolve("main.py"), "older"), lotus.api.Result.ok(list))).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Actions.class);
        app.key("enter").settle(); // the text is not what the list was made for
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("import os\nos.\n");
        assertThat(app.dump()).contains("Import sys dropped");
    }

    /** Moving the caret closes the list, and a hover card does not replace it. */
    @Example
    void theActionListClosesWhenTheCaretMovesAndIsNotReplacedByAHover() {
        var port = new Scripted();
        port.actions = List.of(action(1, "Import sys", "quickfix", sysImport(), false));
        var app = pad(port).doubleClick("main.py").settle();
        app.key(TestKeys.of("code.quick-fix")).settle();
        app.send(new Code.Hovered(3, new lotus.api.Anchor(100, 100, 1200, 800, 0, 20))).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Actions.class);
        app.key("right").settle();
        assertThat(app.state().code().popup()).isEmpty();
    }

    // ---- the hover card -------------------------------------------------------------------------

    private static final java.time.Duration REST = java.time.Duration.ofMillis(600);

    private static final java.time.Duration SECOND = java.time.Duration.ofSeconds(1);

    /** A file for hover tests: {@code value} is on line 1, columns 0 to 5; {@code total} lines in all. */
    private Headless<Pad.Model, Pad.Msg> hoverPad(Scripted port, Pad.Shell shell, int lines) throws IOException {
        var text = new StringBuilder("import os\nvalue = os.path.join(a, b)\nprint(value)\n");
        for (int i = 3; i < lines; i++) {
            text.append("filler = ").append(i).append('\n');
        }
        Files.writeString(root.resolve("hover.py"), text.toString());
        return pad(port, shell).doubleClick("hover.py").settle();
    }

    /** Where line {@code line} (from 0), column {@code col} is on screen: a point in the left half of that character. */
    private static float[] pointAt(Headless<Pad.Model, Pad.Msg> app, int line, int col) {
        var view = app.overlay().editors().values().iterator().next();
        float width = TextMeasurer.monospace().measure("x", view.spec(), Float.POSITIVE_INFINITY).width();
        var row = view.rows().stream().filter(r -> r.number() == line + 1).findFirst().orElseThrow();
        return new float[] {view.left() + col * width + 1, row.y() + view.lineHeight() / 2};
    }

    private static Headless<Pad.Model, Pad.Msg> rest(Headless<Pad.Model, Pad.Msg> app, int line, int col) {
        var at = pointAt(app, line, col);
        return app.hover(at[0], at[1]).advance(REST).settle();
    }

    private static Headless<Pad.Model, Pad.Msg> moveTo(Headless<Pad.Model, Pad.Msg> app, int line, int col) {
        var at = pointAt(app, line, col);
        return app.hover(at[0], at[1]).settle();
    }

    private static java.util.Optional<lotus.core.LayoutBox<Pad.Msg>> find(lotus.core.LayoutBox<Pad.Msg> box,
                                                                       java.util.function.Predicate<lotus.api.Node.Box<Pad.Msg>> test) {
        if (box.content() instanceof lotus.api.Node.Box<Pad.Msg> b && test.test(b)) {
            return java.util.Optional.of(box);
        }
        for (var child : box.children()) {
            var found = find(child, test);
            if (found.isPresent()) {
                return found;
            }
        }
        return java.util.Optional.empty();
    }

    /** The hover card on screen. */
    private static lotus.core.LayoutBox<Pad.Msg> card(Headless<Pad.Model, Pad.Msg> app) {
        return find(app.measured().root(), b -> b.handlers().stream().anyMatch(h -> h instanceof lotus.api.Handler.OnHoverChange<Pad.Msg>))
                .orElseThrow(() -> new AssertionError("no hover card on screen:\n" + app.dump()));
    }

    private static float[] centreOf(lotus.core.Rect r) {
        return new float[] {r.x() + r.width() / 2, r.y() + r.height() / 2};
    }

    private static Headless<Pad.Model, Pad.Msg> open(Headless<Pad.Model, Pad.Msg> app) {
        rest(app, 1, 2);
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class);
        return app;
    }

    /** The texts inside {@code box}, in order. */
    private static List<lotus.api.Node.Text<Pad.Msg>> texts(lotus.core.LayoutBox<Pad.Msg> box) {
        var out = new ArrayList<lotus.api.Node.Text<Pad.Msg>>();
        if (box.content() instanceof lotus.api.Node.Text<Pad.Msg> t) {
            out.add(t);
        }
        box.children().forEach(c -> out.addAll(texts(c)));
        return out;
    }

    @Example
    void theCardReadsInTheCodesFontSelectsAndCopies() throws IOException {
        var port = new Scripted();
        port.hoverText = "The **joined** path, as `os.path` gives it.\n\n```python\nvalue = join(a, b)\n```";
        var shell = new Browser();
        var app = open(hoverPad(port, shell, 3));
        var card = card(app);
        assertThat(((lotus.api.Node.Box<Pad.Msg>) card.content()).style().selectable()).contains(true); // drag over it, ⌘C
        var shown = texts(card);
        assertThat(shown).isNotEmpty().allSatisfy(t -> {
            assertThat(t.style().fontFamily()).contains(Theme.light().fonts().mono());
            assertThat(t.style().fontSize().orElse(0)).isEqualTo((double) app.state().prefs().codeSize());
        });
        var copy = find(card, b -> b.handlers().stream().anyMatch(h -> h instanceof lotus.api.Handler.OnPress<Pad.Msg> p
                && p.message() instanceof Menus.Copy)).orElseThrow();
        var at = centreOf(copy.bounds());
        app.hover(at[0], at[1]).settle().click(at[0], at[1]).settle();
        assertThat(shell.copied).containsExactly("The joined path, as os.path gives it.\nvalue = join(a, b)");
    }

    /** The laid-out boxes of the texts inside {@code box}. */
    private static List<lotus.core.LayoutBox<Pad.Msg>> textBoxes(lotus.core.LayoutBox<Pad.Msg> box) {
        var out = new ArrayList<lotus.core.LayoutBox<Pad.Msg>>();
        if (box.content() instanceof lotus.api.Node.Text<Pad.Msg>) {
            out.add(box);
        }
        box.children().forEach(c -> out.addAll(textBoxes(c)));
        return out;
    }

    @Example
    void aLongNameInTheCardBreaksAtItsEdgeRatherThanBeingCut() throws IOException {
        var port = new Scripted();
        port.hoverText = "```java\nEzyConstant com.tvd12.ezyfoxserver.support.entry.EzyComponentBeanContextEntries"
                + ".componentNameToEventType(String eventName)\n```\n\nSource: *ezyfox-server-support*";
        var app = open(hoverPad(port, new Browser(), 3));
        var card = card(app).bounds();
        assertThat(textBoxes(card(app))).isNotEmpty().allSatisfy(b -> assertThat(b.bounds().x() + b.bounds().width())
                .as("%s inside the card %s", b.bounds(), card).isLessThanOrEqualTo(card.x() + card.width() + 0.5f));
    }

    @Example
    void theCardStaysWhileThePointerMovesAlongTheWordAndOntoTheCard() throws IOException {
        var app = open(hoverPad(new Scripted(), Pad.Shell.NONE, 3));
        var opened = (Code.Hover) app.state().code().popup().orElseThrow();
        for (int col : new int[] {3, 4, 5, 3, 1}) { // along the word, forwards and back
            moveTo(app, 1, col).advance(java.time.Duration.ofMillis(200)).settle();
            assertThat(app.state().code().popup()).contains(opened); // not closed, not reopened, not changed
        }
        var card = centreOf(card(app).bounds());
        app.hover(card[0], card[1]).settle();
        app.advance(SECOND.multipliedBy(3)).settle(); // as long as it is read
        assertThat(app.state().code().popup()).contains(opened);
        moveTo(app, 1, 2).advance(SECOND).settle(); // and back to the word
        assertThat(app.state().code().popup()).hasValueSatisfying(h -> {
            var now = (Code.Hover) h;
            assertThat(now.text().toString()).isEqualTo(opened.text());
            assertThat(now.over()).isEqualTo(opened.over());
            assertThat(now.away()).isFalse();
        });
        assertThat(app.dump()).contains("(module) os");
    }

    private static lotus.core.Interaction.EditorView editorView(Headless<Pad.Model, Pad.Msg> app) {
        return app.overlay().editors().values().iterator().next();
    }

    private static final java.time.Duration STEP = java.time.Duration.ofMillis(10);

    @Example
    void aNameIsTintedAtTheRestInTheSameStepThatAsksTheServer() throws IOException {
        var port = new Scripted();
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        var at = pointAt(app, 1, 2); // "value"
        var anchor = new lotus.api.Anchor(at[0], at[1], 1200, 800, 0, 20);
        var step = Code.update(app.state(), new Code.Hovered(12, anchor), env(port, Pad.Shell.NONE));
        var hover = (Code.Hover) step.state().code().popup().orElseThrow();
        assertThat(hover.ready()).as("the server has not answered").isFalse();
        assertThat(hover.visible()).as("no card yet").isFalse();
        assertThat(hover.tinted()).as("the name is tinted already").contains(new lotus.api.TextRange(10, 15));
        assertThat(step.cmd()).as("and the server is asked").isNotEqualTo(lotus.api.Cmd.none());
        assertThat(port.hovers).as("asked by the command, not by the step").isEmpty();
        var gone = Code.update(step.state(), new Code.Hovered(-1, new lotus.api.Anchor(0, 0, 1200, 800)),
                env(port, Pad.Shell.NONE));
        assertThat(((Code.Hover) gone.state().code().popup().orElseThrow()).tinted()).as("off the word: no tint").isEmpty();
    }

    @Example
    void theTintFollowsThePointerAndTheCardStaysUnderIt() throws IOException {
        var app = hoverPad(new Scripted(), Pad.Shell.NONE, 3);
        rest(app, 1, 2);
        app.frame();
        assertThat(editorView(app).tints()).hasSize(1);
        assertThat(app.dump()).contains("tint=10..15").contains("(module) os");
        moveTo(app, 1, 4).frame(); // along the word
        assertThat(editorView(app).tints()).hasSize(1);
        moveTo(app, 0, 3).frame(); // off the word: the tint goes at once, the card has its grace time
        assertThat(editorView(app).tints()).isEmpty();
        assertThat(app.dump()).contains("(module) os");
    }

    @Example
    void theRestIsTheThirdOfASecondAndTheTintAndTheCardComeWithIt() throws IOException {
        var app = hoverPad(new Scripted(), Pad.Shell.NONE, 3);
        var at = pointAt(app, 1, 2);
        app.hover(at[0], at[1]).settle();
        int tintAt = -1;
        int cardAt = -1;
        for (int ms = 0; ms <= 600 && (tintAt < 0 || cardAt < 0); ms += 10) {
            app.frame();
            if (tintAt < 0 && !editorView(app).tints().isEmpty()) {
                tintAt = ms;
            }
            if (cardAt < 0 && app.dump().contains("(module) os")) {
                cardAt = ms;
            }
            app.advance(STEP).settle();
        }
        System.out.println("hover latency in the headless clock: rest -> tint " + tintAt + " ms, rest -> card " + cardAt + " ms");
        assertThat(tintAt).isBetween((int) Math.round(lotus.core.Interaction.HOVER_REST * 1000) - 10, 320);
        assertThat(cardAt).isEqualTo(tintAt); // a server that answers at once: the card is no later than the tint
    }

    @Example
    void aKeywordAStringAndASpaceGetNeitherATintNorACard() throws IOException {
        var port = new Scripted();
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        rest(app, 0, 2); // "import"
        assertThat(editorView(app).tints()).isEmpty();
        assertThat(app.state().code().popup()).isEmpty();
        rest(app, 1, 5); // the space after "value"
        assertThat(editorView(app).tints()).isEmpty();
        assertThat(app.state().code().popup()).isEmpty();
        assertThat(port.hovers).as("the server is asked about names only").isEmpty();
    }

    @Example
    void anAnswerIsKeptPerWordAndVersionSoComingBackOpensTheCardWithoutAskingAgain() throws IOException {
        var port = new Scripted();
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        rest(app, 1, 2);
        assertThat(port.hovers).containsExactly("1:2");
        moveTo(app, 0, 2); // onto a keyword, and the card's grace time passes
        app.advance(SECOND).settle();
        assertThat(app.state().code().popup()).isEmpty();
        var at = pointAt(app, 1, 3);
        app.hover(at[0], at[1]).advance(REST).frame(); // rested again: one frame, no waiting for a server
        assertThat(app.state().code().popup()).hasValueSatisfying(h -> assertThat(((Code.Hover) h).ready()).isTrue());
        assertThat(app.dump()).contains("(module) os");
        assertThat(port.hovers).as("no new request").hasSize(1);
        app.key("end").type("x").settle(); // another version of the text: asked again
        moveTo(app, 0, 2);
        rest(app, 1, 3);
        assertThat(port.hovers).hasSize(2);
    }

    @Example
    void theCardClosesOnlyAfterThePointerHasLeftBothForTheGraceTime() throws IOException {
        var app = open(hoverPad(new Scripted(), Pad.Shell.NONE, 3));
        moveTo(app, 0, 3); // another line, off the word and clear of the card
        app.advance(Code.HOVER_GRACE.minusMillis(50)).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class);
        moveTo(app, 1, 3); // back in time: the grace is forgotten
        app.advance(SECOND).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class);
        moveTo(app, 0, 3);
        app.advance(Code.HOVER_GRACE.minusMillis(50)).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class); // a new count, not the old one
        app.advance(java.time.Duration.ofMillis(100)).settle();
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void leavingTheCardForSomewhereElseClosesItAfterTheGraceTimeToo() throws IOException {
        var app = open(hoverPad(new Scripted(), Pad.Shell.NONE, 3));
        var card = centreOf(card(app).bounds());
        app.hover(card[0], card[1]).settle();
        app.hover(5, 790).settle(); // the status bar
        app.advance(Code.HOVER_GRACE.minusMillis(50)).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class);
        app.advance(java.time.Duration.ofMillis(100)).settle();
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void anotherWordGetsItsOwnCard() throws IOException {
        var port = new Scripted();
        var app = open(hoverPad(port, Pad.Shell.NONE, 3));
        port.hoverText = "second";
        rest(app, 2, 1); // `print`, resting there past the grace time
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class);
        assertThat(app.dump()).contains("second").doesNotContain("(module) os");
    }

    @Example
    void typingClosesTheCard() throws IOException {
        var app = open(hoverPad(new Scripted(), Pad.Shell.NONE, 3));
        app.key("end").type("x").settle();
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void scrollingTheEditorClosesTheCardButScrollingTheCardDoesNot() throws IOException {
        var port = new Scripted();
        port.hoverText = String.join("\n\n", java.util.Collections.nCopies(40, "A paragraph of documentation."));
        var app = open(hoverPad(port, Pad.Shell.NONE, 120));
        var card = card(app).bounds();
        assertThat(card.height()).isLessThanOrEqualTo(360f); // bounded, not off the window
        float first = app.overlay().editors().values().iterator().next().rows().getFirst().number();
        float before = card(app).children().getFirst().bounds().y();
        var at = centreOf(card);
        app.scroll(at[0], at[1], 80).settle();
        assertThat(card(app).children().getFirst().bounds().y()).isLessThan(before); // the card's text moved up
        assertThat((float) app.overlay().editors().values().iterator().next().rows().getFirst().number()).isEqualTo(first); // not the editor
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class);
        var word = pointAt(app, 1, 2);
        app.hover(word[0], word[1]).settle();
        app.scroll(word[0], word[1], 80).settle();
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void escapeClosesTheCard() throws IOException {
        var app = open(hoverPad(new Scripted(), Pad.Shell.NONE, 3));
        app.key("escape").settle();
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void aClickInTheEditorClosesTheCardButAClickInItDoesNot() throws IOException {
        var app = open(hoverPad(new Scripted(), Pad.Shell.NONE, 3));
        var card = centreOf(card(app).bounds());
        app.click(card[0], card[1]).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class);
        var elsewhere = pointAt(app, 0, 3);
        app.click(elsewhere[0], elsewhere[1]).settle();
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void switchingTabClosesTheCard() throws IOException {
        var app = open(hoverPad(new Scripted(), Pad.Shell.NONE, 3));
        app.send(new Pad.Open(root.resolve("lib.py"), true)).settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void aCompletionListReplacesTheCardAndKeepsItOut() throws IOException {
        var port = new Scripted();
        var app = open(hoverPad(port, Pad.Shell.NONE, 3));
        var doc = app.state().doc().orElseThrow();
        var items = List.of(new Lsp.Completion("path", "module", "path", Lsp.Kind.MODULE, Optional.empty(), "path"));
        app.send(new Code.Completed(doc.id(), 0, lotus.api.Result.ok(items))).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Completions.class);
        rest(app, 2, 1);
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Completions.class);
    }

    @Example
    void theChosenCompletionIsResolvedAndItsDocumentationShownBesideTheList() throws IOException {
        var port = new Scripted();
        var app = open(hoverPad(port, Pad.Shell.NONE, 3));
        var doc = app.state().doc().orElseThrow();
        var items = List.of(unresolved("path", 1), unresolved("pathsep", 2), new Lsp.Completion("getcwd", "", "getcwd",
                Lsp.Kind.FUNCTION, Optional.empty(), "z")); // listed by the sort key: path, pathsep, getcwd
        app.send(new Code.Completed(doc.id(), 0, lotus.api.Result.ok(items))).settle();

        assertThat(port.resolves).containsExactly("path");
        var list = (Code.Completions) app.state().code().popup().orElseThrow();
        assertThat(list.all().getFirst().doc()).isEqualTo("The **path** module.");
        assertThat(list.all().getFirst().unresolved()).isFalse();
        assertThat(app.dump()).contains("completion-doc").contains("text \"path \"");

        app.send(new Code.Move(1)).settle();
        assertThat(port.resolves).containsExactly("path", "pathsep");
        app.send(new Code.Move(-1)).settle();
        assertThat(port.resolves).as("a resolved item is not asked again").containsExactly("path", "pathsep");
        app.send(new Code.Move(2)).settle();
        assertThat(port.resolves).as("an item the server cannot resolve is not asked").hasSize(2);
        assertThat(app.dump()).as("no documentation, no card").doesNotContain("completion-doc");
    }

    @Example
    void aCompletionTypedBeforeItWasResolvedGetsItsImportWhenTheAnswerComes() throws IOException {
        var port = new Scripted();
        var app = open(hoverPad(port, Pad.Shell.NONE, 3));
        var doc = app.state().doc().orElseThrow();
        int line = doc.text().toString().indexOf("print");
        app.send(new Code.GoTo(doc.path().orElseThrow(), new Lsp.Span(Lsp.pos(doc.text(), line),
                Lsp.pos(doc.text(), line)))).settle();
        var items = List.of(unresolved("pathlib", 1));
        app.send(new Code.Completed(doc.id(), line, lotus.api.Result.ok(items)));
        app.send(new Code.Accept()); // before the list's resolve came back
        app.settle();

        var after = app.state().doc().orElseThrow();
        assertThat(after.text().toString()).startsWith("import pathlib\nimport os\n")
                .contains("\npathlibprint(value)\n");
        assertThat(after.caret().index()).isEqualTo(after.text().toString().indexOf("pathlibprint") + "pathlib".length());
    }

    @Example
    void aSnippetSelectsItsPlacesOneTabAtATime() throws IOException {
        var app = open(hoverPad(new Scripted(), Pad.Shell.NONE, 3));
        var doc = app.state().doc().orElseThrow();
        int line = doc.text().toString().indexOf("print");
        app.send(new Code.GoTo(doc.path().orElseThrow(), new Lsp.Span(Lsp.pos(doc.text(), line),
                Lsp.pos(doc.text(), line)))).settle();
        var read = Snippet.parse("join(${1:a}, ${2:b})$0");
        var item = new Lsp.Completion("join", "", read.text(), Lsp.Kind.FUNCTION, Optional.empty(), "join", List.of(),
                "", 0, read.stops());
        app.send(new Code.Completed(doc.id(), line, lotus.api.Result.ok(List.of(item)))).settle();
        app.send(new Code.Accept()).settle();

        assertThat(app.state().doc().orElseThrow().text().toString()).contains("\njoin(a, b)print(value)");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(line + 5, line + 6));
        var text = app.state().doc().orElseThrow().text();
        app.send(new Pad.Edit(lotus.api.Change.of(text, lotus.api.Delta.replace(text.length(), line + 5, line + 6,
                lotus.api.Rope.of("first"))))).settle();
        app.key("tab").settle(); // the editor's Tab, taken while the snippet is filled in
        assertThat(app.state().doc().orElseThrow().text().toString()).contains("\njoin(first, b)print(value)");
        assertThat(app.state().found()).as("the second place, moved by what was typed")
                .contains(new lotus.api.TextRange(line + 12, line + 13));
        app.send(new Code.PreviousStop()).settle();
        assertThat(app.state().found()).contains(new lotus.api.TextRange(line + 5, line + 10));
        app.send(new Code.NextStop()).send(new Code.NextStop()).settle();
        assertThat(app.state().found()).as("the final place").contains(new lotus.api.TextRange(line + 14, line + 14));
        app.send(new Code.NextStop()).settle();
        assertThat(app.state().code().tabstops()).as("Tab at the final place ends the snippet").isEmpty();
    }

    @Example
    void aCompletionThatAsksForTheSignatureShowsItInsideTheCall() throws IOException {
        var port = new Scripted();
        port.signature = Optional.of(new Lsp.Signature("join(a: str, *paths: str) -> str", ""));
        var app = open(hoverPad(port, Pad.Shell.NONE, 3));
        var doc = app.state().doc().orElseThrow();
        int line = doc.text().toString().indexOf("print");
        app.send(new Code.GoTo(doc.path().orElseThrow(), new Lsp.Span(Lsp.pos(doc.text(), line),
                Lsp.pos(doc.text(), line)))).settle();
        var read = Snippet.parse("join($1)$0");
        var call = new Lsp.Completion("join", "", read.text(), Lsp.Kind.FUNCTION, Optional.empty(), "join", List.of(),
                "", 0, read.stops(), "editor.action.triggerParameterHints");
        app.send(new Code.Completed(doc.id(), line, lotus.api.Result.ok(List.of(call)))).settle();
        app.send(new Code.Accept()).settle();

        assertThat(app.state().found()).contains(new lotus.api.TextRange(line + 5, line + 5));
        assertThat(app.state().code().popup()).as("the signature of the call it opened")
                .containsInstanceOf(Code.Signature.class);
    }

    private static Lsp.Completion unresolved(String label, long ref) {
        return new Lsp.Completion(label, "", label, Lsp.Kind.MODULE, Optional.empty(), label, List.of(), "", ref);
    }

    @Example
    void aLateAnswerForAPointerThatMovedOnShowsNothing() throws IOException {
        var app = hoverPad(new Scripted(), Pad.Shell.NONE, 3);
        var at = pointAt(app, 1, 2);
        app.hover(at[0], at[1]).advance(REST); // asked, not yet answered
        moveTo(app, 0, 3);
        app.advance(java.time.Duration.ofMillis(400)).settle(); // the answer shows, then the grace time ends it
        assertThat(app.state().code().popup()).isEmpty();
    }

    @Example
    void theCardShowsMarkdownNotItsMarks() throws IOException {
        var port = new Scripted();
        port.hoverText = "```java\nvoid com.example.Handler.setCommand(String command)\n```\n\n---\n\n"
                + "Source: *[example-support](file:///tmp/example/Handler.java#15)*\n\nUse **both** and `code`.";
        var app = open(hoverPad(port, Pad.Shell.NONE, 3));
        var dump = app.dump();
        assertThat(dump).contains("text \"example-support\"").contains("text \"void com.example.Handler.setCommand(String command)\"")
                .contains("text \"both \"").contains("text \"code\""); // a word carries the space after it
        var shown = dump.lines().filter(l -> l.contains("text \"")).toList();
        assertThat(shown).isNotEmpty().noneMatch(l -> l.contains("file:") || l.contains("*") || l.contains("`")
                || l.contains("]("));
    }

    private Headless<Pad.Model, Pad.Msg> withLink(String markdown, Pad.Shell shell) throws IOException {
        var port = new Scripted();
        port.hoverText = markdown;
        return open(hoverPad(port, shell, 3));
    }

    private static void clickLink(Headless<Pad.Model, Pad.Msg> app) {
        var link = find(app.measured().root(), b -> b.handlers().stream().anyMatch(h -> h instanceof lotus.api.Handler.OnPress<Pad.Msg> p
                && p.message() instanceof Code.OpenLink)).orElseThrow(() -> new AssertionError("no link on screen:\n" + app.dump()));
        var at = centreOf(link.bounds());
        app.click(at[0], at[1]).settle();
    }

    @Example
    void aFileLinkOpensTheFileAtTheLineOfItsFragmentAndGoBackReturns() throws IOException {
        var target = root.resolve("lib.py");
        var app = withLink("See [lib](" + target.toUri() + "#2)", Pad.Shell.NONE);
        clickLink(app);
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(13, 13)); // line 2 of "def greet():\n    pass\n"
        assertThat(app.state().code().popup()).isEmpty();
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("hover.py");
    }

    @Example
    void aLinkWithLAndALineWorksAndAFileOutsideTheProjectStillOpens() throws IOException {
        var outside = Files.createTempDirectory("outside").toRealPath();
        try {
            var file = outside.resolve("Handler.java");
            Files.writeString(file, "a\nb\nc\nd\n");
            var app = withLink("[handler](" + file.toUri() + "#L3)", Pad.Shell.NONE);
            clickLink(app);
            assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Handler.java");
            assertThat(app.state().found()).contains(new lotus.api.TextRange(4, 4)); // the start of line 3
            app.key("ctrl-minus").settle();
            assertThat(app.state().doc().orElseThrow().name()).isEqualTo("hover.py");
        } finally {
            try (var walk = Files.walk(outside)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
            }
        }
    }

    @Example
    void anHttpLinkGoesToTheBrowserAndOtherLinksDoNothing() throws IOException {
        var browser = new Browser();
        var app = withLink("[docs](https://example.com/docs?a=1&b=2)", browser);
        clickLink(app);
        assertThat(browser.browsed).containsExactly("https://example.com/docs?a=1&b=2");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("hover.py");
        var other = withLink("[mail](mailto:someone@example.com) and [rel](../x.md)", browser);
        clickLink(other);
        assertThat(browser.browsed).hasSize(1);
        assertThat(other.state().doc().orElseThrow().name()).isEqualTo("hover.py");
    }

    // ---- command-click ------------------------------------------------------------------------

    /** The point in the left half of line {@code line}, column {@code col}, by the widths the editor measures. */
    private static float[] spot(Headless<Pad.Model, Pad.Msg> app, int line, int col) {
        var view = app.overlay().editors().values().iterator().next();
        var row = view.rows().stream().filter(r -> r.number() == line + 1).findFirst().orElseThrow();
        float x = TextMeasurer.monospace().caretX("x".repeat(Math.max(col, 0)), view.spec(), Math.max(col, 0));
        return new float[] {view.left() + x + 1, row.y() + view.lineHeight() / 2};
    }

    @Example
    void aCommandClickOnANameAsksTheServerThereOpensTheFileItAnswersAndGoBackReturns() throws IOException {
        var port = new Scripted();
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        var at = spot(app, 1, 2); // inside "value"
        app.holdCommand().click(at[0], at[1]).settle();
        assertThat(port.definitions).containsExactly("hover.py 1:2");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(4, 9));
        app.release().key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("hover.py");
        assertThat(app.state().doc().orElseThrow().caret().index()).as("back where the click put the caret").isEqualTo(12);
    }

    /** On a definition itself (line 1's "value" is where the server says it is defined), the click lists its uses. */
    @Example
    void aCommandClickOnTheDefinitionItselfListsItsReferences() throws IOException {
        var port = new Scripted();
        port.defined = file -> List.of(new Lsp.Location(file, new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 5))));
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        var at = spot(app, 1, 2);
        app.holdCommand().click(at[0], at[1]).settle();
        assertThat(port.definitions).containsExactly("hover.py 1:2");
        assertThat(app.state().docs().getFirst().name()).as("no jump: it is here").isEqualTo("hover.py");
        var results = References.newest(app.state()).orElseThrow();
        assertThat(results.name()).isEqualTo("References: value");
        assertThat(References.navigable(results.view())).hasSize(2);
        app.release();
        ReferencesFixture.clickRow(app, "def greet():"); // a row is a click from its place, shown beside the results
        assertThat(app.state().panes().split()).isTrue();
    }

    /** The server names the clicked file through another path to it (a link): still the definition itself. */
    @Example
    void theDefinitionItselfIsKnownWhenTheServerNamesTheFileThroughALink() throws IOException {
        var link = root.resolveSibling(root.getFileName() + "-link");
        Files.createSymbolicLink(link, root);
        try {
            var port = new Scripted();
            port.defined = file -> List.of(new Lsp.Location(link.resolve(file.getFileName().toString()),
                    new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 5))));
            var app = hoverPad(port, Pad.Shell.NONE, 3);
            var at = spot(app, 1, 2);
            app.holdCommand().click(at[0], at[1]).settle();
            assertThat(app.state().tab().orElseThrow()).isInstanceOf(Pad.Results.class);
        } finally {
            Files.delete(link);
        }
    }

    /** Several definitions (overloads, a declaration and its implementation) are listed to choose from, not jumped to. */
    @Example
    void aCommandClickOnANameDefinedInSeveralPlacesListsThem() throws IOException {
        Files.writeString(root.resolve("other.py"), "def value():\n    pass\n");
        var port = new Scripted();
        var lib = new Lsp.Location(root.resolve("lib.py"), new Lsp.Span(new Lsp.Pos(0, 4), new Lsp.Pos(0, 9)));
        var other = new Lsp.Location(root.resolve("other.py"), new Lsp.Span(new Lsp.Pos(0, 4), new Lsp.Pos(0, 9)));
        port.defined = file -> List.of(lib, other, lib); // the same place twice counts once
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        var at = spot(app, 2, 7); // "value" in print(value)
        app.holdCommand().click(at[0], at[1]).settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("hover.py");
        assertThat(app.state().menu().orElseThrow().target()).isInstanceOf(Menus.Choose.class);
        var choice = ((Menus.Choose) app.state().menu().orElseThrow().target()).choice();
        assertThat(choice.query().title()).isEqualTo("Definitions");
        assertThat(choice.query().symbol()).isEqualTo("value");
        assertThat(choice.rows()).extracting(h -> h.file().getFileName().toString()).containsExactly("lib.py", "other.py");
        assertThat(app.dump()).contains("lib.py:1").contains("other.py:1").contains("def value():");
        app.key("down").key("enter").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("other.py");
        // F12 shows them the same way
        app.key("ctrl-minus").settle();
        app.key("f12").settle();
        assertThat(((Menus.Choose) app.state().menu().orElseThrow().target()).choice().query().title()).startsWith("Definitions");
    }

    @Example
    void aCommandClickWhereTheServerFailsSaysWhatF12Says() throws IOException {
        var port = new Scripted();
        port.failing = true;
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        var at = spot(app, 1, 2);
        app.holdCommand().click(at[0], at[1]).settle();
        assertThat(app.dump()).contains("Go to definition failed").contains("server gone");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("hover.py");
    }

    @Example
    void aCommandClickOnAFileWithoutAServerOnlyMovesTheCaret() throws IOException {
        Files.writeString(root.resolve("notes.txt"), "alpha beta\n");
        var port = new Scripted();
        var app = pad(port).doubleClick("notes.txt").settle();
        var at = spot(app, 0, 7);
        app.holdCommand().click(at[0], at[1]).settle();
        assertThat(port.definitions).isEmpty();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("notes.txt");
        assertThat(app.state().doc().orElseThrow().caret().index()).isEqualTo(7);
        assertThat(app.dump()).doesNotContain("No language server");
    }

    @Example
    void aCommandClickOnWhitespaceOrPunctuationOrPastTheLineIsAPlainClick() throws IOException {
        var port = new Scripted();
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        for (var col : new int[] {5, 6, 10, 20}) { // the space after "value", the "=", the "." and the "(" of the call
            var at = spot(app, 1, col);
            app.advance(SECOND).holdCommand().click(at[0], at[1]).settle();
        }
        var end = spot(app, 1, 60);
        app.advance(SECOND).click(end[0], end[1]).settle();
        assertThat(port.definitions).isEmpty();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("hover.py");
    }

    private static final java.time.Duration PROBE = Code.LINK_REST.plusMillis(50);

    @Example
    void theNameUnderThePointerIsTheLinkWhileTheKeyIsHeldAndOnlyWhereAServerAnswers() throws IOException {
        var port = new Scripted();
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        var at = spot(app, 1, 2);
        app.hover(at[0], at[1]).settle();
        assertThat(app.state().code().link()).as("no key, no link").isEmpty();
        app.holdCommand().settle();
        assertThat(app.state().code().link()).as("not before the server has said so").isEmpty();
        assertThat(port.definitions).as("not asked before the pointer rests").isEmpty();
        app.settle().advance(PROBE).settle();
        var doc = app.state().doc().orElseThrow();
        assertThat(port.definitions).containsExactly("hover.py 1:0");
        assertThat(app.state().code().link()).contains(new Code.Link(doc.id(), new lotus.api.TextRange(10, 15)));
        assertThat(app.overlay().editors().values().iterator().next().links()).hasSize(1);
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.HAND);
        var next = spot(app, 1, 8); // "os"
        app.hover(next[0], next[1]).settle().advance(PROBE).settle();
        assertThat(app.state().code().link()).contains(new Code.Link(doc.id(), new lotus.api.TextRange(18, 20)));
        var space = spot(app, 1, 5);
        app.hover(space[0], space[1]).settle();
        assertThat(app.state().code().link()).as("a space is no name").isEmpty();
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.TEXT);
        app.hover(at[0], at[1]).settle();
        assertThat(app.state().code().link()).as("answered before: shown at once").isNotEmpty();
        assertThat(port.definitions).as("and not asked again for the same text").hasSize(2);
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.HAND);
        app.release().settle();
        assertThat(app.state().code().link()).isEmpty();
        assertThat(app.overlay().editors().values().iterator().next().links()).isEmpty();
        assertThat(app.cursor()).as("the key is up: the I-beam, with the pointer where it was")
                .isEqualTo(lotus.api.Cursor.TEXT);
    }

    @Example
    void aKeywordIsNeverALinkAndTheServerIsNotAskedAboutIt() throws IOException {
        var port = new Scripted();
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        var at = spot(app, 0, 2); // "import"
        app.hover(at[0], at[1]).holdCommand().settle().advance(PROBE).settle();
        assertThat(app.state().code().link()).isEmpty();
        assertThat(app.overlay().editors().values().iterator().next().links()).isEmpty();
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.TEXT);
        assertThat(port.definitions).isEmpty();
        app.release().click(at[0], at[1]).holdCommand().click(at[0], at[1]).settle();
        assertThat(port.definitions).as("a command-click on a keyword is a plain click").isEmpty();
    }

    @Example
    void commentsStringsNumbersAndLiteralsAreNotLinksEither() throws IOException {
        Files.writeString(root.resolve("words.py"), "# a comment here\nname = 'quoted words'\nn = 42 + 1\nok = True\n");
        var port = new Scripted();
        var app = pad(port).doubleClick("words.py").settle();
        for (var spot : new int[][] {{0, 4}, {1, 10}, {2, 5}, {3, 7}}) { // comment, string, number, True
            var at = spot(app, spot[0], spot[1]);
            app.hover(at[0], at[1]).holdCommand().settle().advance(PROBE).settle();
            assertThat(app.state().code().link()).as("%s", java.util.Arrays.toString(spot)).isEmpty();
            app.release().settle();
        }
        assertThat(port.definitions).isEmpty();
        var name = spot(app, 1, 1); // "name"
        app.hover(name[0], name[1]).holdCommand().settle().advance(PROBE).settle();
        assertThat(app.state().code().link()).as("a plain name still is").isNotEmpty();
    }

    @Example
    void aNameTheServerHasNoDefinitionForIsNotALinkAndAFailureIsNotAnAnswer() throws IOException {
        var port = new Scripted();
        port.undefined = true;
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        var at = spot(app, 1, 2);
        app.hover(at[0], at[1]).holdCommand().settle().advance(PROBE).settle();
        assertThat(port.definitions).hasSize(1);
        assertThat(app.state().code().link()).isEmpty();
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.TEXT);
        var other = spot(app, 1, 8);
        app.hover(other[0], other[1]).hover(at[0], at[1]).settle();
        assertThat(port.definitions).as("what the server said is kept for the same text").hasSize(1);
        port.undefined = false;
        port.failing = true;
        app.hover(other[0], other[1]).settle().advance(PROBE).settle();
        assertThat(app.state().code().link()).as("a failing server: no link").isEmpty();
        port.failing = false;
        app.hover(at[0], at[1]).hover(other[0], other[1]).settle().advance(PROBE).settle();
        assertThat(app.state().code().link()).as("a failure is no answer: asked again").isNotEmpty();
    }

    @Example
    void anEditForgetsWhatTheServerSaid() throws IOException {
        var port = new Scripted();
        port.undefined = true;
        var app = hoverPad(port, Pad.Shell.NONE, 3);
        var at = spot(app, 1, 2);
        app.hover(at[0], at[1]).holdCommand().settle().advance(PROBE).settle();
        assertThat(app.state().code().link()).isEmpty();
        port.undefined = false;
        app.release().click(at[0], at[1]).type("x").settle();
        app.hover(at[0], at[1]).holdCommand().settle().advance(PROBE).settle();
        assertThat(port.definitions).as("asked again for the new text").hasSize(2);
        assertThat(app.state().code().link()).isNotEmpty();
    }

    @Example
    void theEditorsTextIsAnIBeamItsLineNumbersAnArrowAndTheSidebarSplitterResizes() throws IOException {
        var app = hoverPad(new Scripted(), Pad.Shell.NONE, 3);
        var at = spot(app, 1, 2);
        app.hover(at[0], at[1]).settle();
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.TEXT);
        var editor = app.overlay().editors().values().iterator().next();
        app.hover(editor.left() / 2, at[1]).settle();
        assertThat(app.cursor()).as("over the line numbers").isEqualTo(lotus.api.Cursor.ARROW);
        var splitter = find(app.measured().root(), b -> b.handlers().stream().anyMatch(h -> h instanceof lotus.api.Handler.OnDrag<Pad.Msg> d
                && d.axis() == lotus.api.Axis.ROW) && b.style().width().isPresent()
                && b.style().width().getAsDouble() == Pad.SPLITTER).orElseThrow(() -> new AssertionError("no splitter:\n" + app.dump()));
        var middle = centreOf(splitter.bounds());
        app.hover(middle[0], middle[1]).settle();
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.RESIZE_COLUMN);
    }

    @Example
    void aLinkInTheCardIsAHandAndTheRestOfTheCardIsAnArrow() throws IOException {
        var app = withLink("See [lib](" + root.resolve("lib.py").toUri() + "#2) for more words in the card", Pad.Shell.NONE);
        var link = find(app.measured().root(), b -> b.handlers().stream().anyMatch(h -> h instanceof lotus.api.Handler.OnPress<Pad.Msg> p
                && p.message() instanceof Code.OpenLink)).orElseThrow(() -> new AssertionError("no link on screen:\n" + app.dump()));
        var on = centreOf(link.bounds());
        app.hover(on[0], on[1]).settle();
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.HAND);
        var card = card(app).bounds();
        app.hover(card.x() + card.width() - 2, card.y() + card.height() - 2).settle();
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.ARROW);
    }

    @Example
    void noLinkAppearsInAFileWithoutAServer() throws IOException {
        Files.writeString(root.resolve("notes.txt"), "alpha beta\n");
        var app = pad(new Scripted()).doubleClick("notes.txt").settle();
        var at = spot(app, 0, 2);
        app.hover(at[0], at[1]).holdCommand().settle();
        assertThat(app.state().code().link()).isEmpty();
        assertThat(app.cursor()).isEqualTo(lotus.api.Cursor.TEXT);
    }

    /** Settings ▸ Languages & Tools: completions and signatures as you type, the problems shown, their notes. */
    @Example
    void typingAsksForCompletionsAndSignaturesOnlyWhenTheSettingsSay() {
        var port = new Scripted();
        port.signature = Optional.of(new Lsp.Signature("pathsep(sep: str) -> str", "Joins the paths."));
        var app = pad(port).doubleClick("main.py").settle();
        app.send(new Settings.Set("show_completions_on_input", "false"))
                .send(new Settings.Set("auto_signature_help", "false")).settle();
        app.key("down").key("end").type("p").frame().settle();
        assertThat(app.state().code().popup()).isEmpty();
        app.type("(").frame().settle();
        assertThat(app.state().code().popup()).isEmpty();
        app.key(TestKeys.of("code.signature")).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Signature.class);
    }

    @Example
    void theProblemsShownFollowTheLeastSeverityAndMayBeNotedAfterTheirLines() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        var file = root.resolve("main.py");
        var error = new Lsp.Diagnostic(new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 2)), Lsp.Severity.ERROR,
                "\"os.\" is incomplete\nmore", "Pyright");
        var hint = new Lsp.Diagnostic(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 6)), Lsp.Severity.HINT,
                "unused", "Pyright");
        app.send(new Code.Event(new Lsp.Diagnostics(file, List.of(error, hint)))).settle();
        java.util.function.Supplier<lotus.core.Interaction.EditorView> view =
                () -> app.overlay().editors().values().iterator().next();
        assertThat(view.get().squiggles()).hasSize(2);
        assertThat(view.get().decorations().notes()).isEmpty();
        app.send(new Settings.Set("diagnostics_max_severity", "warning")).settle();
        assertThat(view.get().squiggles()).hasSize(1);
        app.send(new Settings.Set("diagnostics.inline.enabled", "true")).settle();
        assertThat(view.get().decorations().notes()).extracting(lotus.core.Interaction.GhostText::text)
                .containsExactly("\"os.\" is incomplete");
        app.send(new Settings.Set("diagnostics_max_severity", "off")).settle();
        assertThat(view.get().squiggles()).isEmpty();
        assertThat(view.get().decorations().notes()).isEmpty();
    }

    @Example
    void hoverCardsCanBeTurnedOffAndWaitTheirDelay() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        java.util.function.Supplier<lotus.api.Node.Editor<?>> editor = () -> (lotus.api.Node.Editor<?>) app.overlay()
                .editors().values().iterator().next().box().content();
        assertThat(editor.get().assist().onHover()).isPresent();
        assertThat(editor.get().assist().options().hoverDelay()).isEqualTo(0.3);
        app.send(new Settings.Set("hover_popover_delay", "800")).settle();
        assertThat(editor.get().assist().options().hoverDelay()).isEqualTo(0.8);
        app.send(new Settings.Set("hover_popover_enabled", "false")).settle();
        assertThat(editor.get().assist().onHover()).isEmpty();
    }
}
