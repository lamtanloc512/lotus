package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.time.Duration;
import java.util.function.Consumer;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.TextRange;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The symbol pickers, headless, with a scripted server. */
class SymbolsTest {

    private static final String MAIN = "class Greeter:\n    def hello(self):\n        pass\n    def run(self):\n        pass\n";

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("symbols").toRealPath();
        Files.writeString(root.resolve("main.py"), MAIN);
        Files.writeString(root.resolve("lib.py"), "def greet():\n    pass\n\ndef runner():\n    pass\n");
        Files.writeString(root.resolve("notes.txt"), "plain\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Lsp.Symbol symbol(String file, String name, Lsp.SymbolKind kind, String container, int line, int from, int depth) {
        return new Lsp.Symbol(name, kind, container, new Lsp.Location(root.resolve(file),
                new Lsp.Span(new Lsp.Pos(line, from), new Lsp.Pos(line, from + name.length()))), depth);
    }

    /** What main.py's server answers for the file. */
    private List<Lsp.Symbol> mainSymbols() {
        return List.of(symbol("main.py", "Greeter", Lsp.SymbolKind.CLASS, "", 0, 6, 0),
                symbol("main.py", "hello", Lsp.SymbolKind.FUNCTION, "Greeter", 1, 8, 1),
                symbol("main.py", "run", Lsp.SymbolKind.FUNCTION, "Greeter", 3, 8, 1));
    }

    /** Answers like a Python server; records what it was asked. */
    final class Scripted implements LanguagePort {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        List<Lsp.Symbol> fileSymbols = mainSymbols();
        /** What every workspace query answers. */
        List<Lsp.Symbol> projectSymbols = List.of();
        /** What a workspace query answers when it is not the same for every query. */
        java.util.function.Function<String, List<Lsp.Symbol>> answer = q -> projectSymbols;
        boolean running = true;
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
        public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
            return List.of();
        }

        @Override
        public List<Lsp.Symbol> documentSymbols(Path file) throws Exception {
            log.add("document " + file.getFileName());
            if (failing) {
                throw new IOException("server gone");
            }
            return fileSymbols;
        }

        @Override
        public List<Lsp.Symbol> workspaceSymbols(String query) throws Exception {
            log.add("workspace " + query);
            if (failing) {
                throw new IOException("server gone");
            }
            return answer.apply(query);
        }

        @Override
        public boolean running() {
            return running;
        }

        @Override
        public void events(Consumer<Lsp.Event> emit) {
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad(Scripted port) {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, port);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR))
                .send(new Settings.Set(Toolbar.BREADCRUMBS, "false")).settle(); // its outline would be one more ask
    }

    private static List<String> names(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().code().symbols().rows().stream().map(Lsp.Symbol::name).toList();
    }

    // ---- Go to Symbol in File ------------------------------------------------------------------

    @Example
    void theFileKeyAsksTheServerOnceAndListsWhatItAnswersInDocumentOrder() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        assertThat(port.log).isEmpty();
        app.key("mod-shift-o").settle();
        assertThat(port.log).containsExactly("document main.py");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
        assertThat(names(app)).containsExactly("Greeter", "hello", "run");
        var dump = app.dump();
        assertThat(dump).contains("\"Greeter\"").contains("\"hello\"").contains("\"run\"");
        assertThat(dump.indexOf("\"Greeter\"")).isLessThan(dump.indexOf("\"hello\""));
        assertThat(dump.indexOf("\"hello\"")).isLessThan(dump.indexOf("\"run\""));
        assertThat(dump).contains("3 symbols");
    }

    @Example
    void theListSaysItIsLoadingUntilTheServerAnswers() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key("mod-shift-o").frame(); // the request is out; its answer waits for the next frame
        assertThat(app.state().code().symbols().load()).isInstanceOf(Symbols.Loading.class);
        assertThat(app.dump()).contains("Loading symbols…");
        app.settle();
        assertThat(app.dump()).doesNotContain("Loading symbols…").contains("\"hello\"");
    }

    @Example
    void typingFiltersByNameAndRanksStartsWithBeforeContainsBeforeScatteredLetters() {
        var port = new Scripted();
        port.fileSymbols = List.of(symbol("main.py", "prune", Lsp.SymbolKind.FUNCTION, "", 0, 4, 0),
                symbol("main.py", "Runner", Lsp.SymbolKind.CLASS, "", 1, 6, 0),
                symbol("main.py", "r_u_n", Lsp.SymbolKind.VARIABLE, "", 2, 0, 0),
                symbol("main.py", "run", Lsp.SymbolKind.FUNCTION, "", 3, 4, 0),
                symbol("main.py", "other", Lsp.SymbolKind.FIELD, "", 4, 0, 0));
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        assertThat(names(app)).containsExactly("prune", "Runner", "r_u_n", "run", "other");
        app.type("RUN").frame().settle();
        assertThat(app.state().code().symbols().typed()).isEqualTo("RUN");
        assertThat(names(app)).containsExactly("run", "Runner", "prune", "r_u_n");
        assertThat(port.log).containsExactly("document main.py"); // typing filters here, it asks nothing
    }

    @Example
    void atMostFiftyRowsAreKept() {
        var port = new Scripted();
        var many = new ArrayList<Lsp.Symbol>();
        for (int i = 0; i < 80; i++) {
            many.add(symbol("main.py", "item" + i, Lsp.SymbolKind.VARIABLE, "", 0, 0, 0));
        }
        port.fileSymbols = many;
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        assertThat(names(app)).hasSize(Symbols.MAX_ROWS).startsWith("item0");
        assertThat(app.dump().split("\"item", -1).length - 1).isLessThanOrEqualTo(Symbols.MAX_ROWS);
    }

    @Example
    void arrowsChooseARowAndEnterJumpsThereAndGoBackReturns() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("down").key("down").settle();
        int before = app.state().doc().orElseThrow().caret().index();
        app.key("mod-shift-o").settle();
        app.key("down").frame();
        assertThat(app.state().code().symbols().selected()).isEqualTo(1);
        app.key("down").frame().key("down").frame(); // wraps round to the first
        assertThat(app.state().code().symbols().selected()).isEqualTo(0);
        app.key("up").frame();
        assertThat(app.state().code().symbols().selected()).isEqualTo(2);
        app.key("enter").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        int run = MAIN.indexOf("run");
        assertThat(app.state().found()).contains(new TextRange(run, run + 3));
        app.key("ctrl-minus").settle();
        assertThat(app.state().found()).contains(new TextRange(before, before));
    }

    @Example
    void aClickOnARowJumpsAndEscapeClosesTheBarWithoutMoving() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        app.key("escape").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.state().found()).isEmpty();
        app.key("mod-shift-o").settle();
        app.clickOn("hello").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        int hello = MAIN.indexOf("hello");
        assertThat(app.state().found()).contains(new TextRange(hello, hello + 5));
    }

    @Example
    void aFileNoServerServesSaysSoAndOpensNoBar() {
        var port = new Scripted();
        var app = pad(port).doubleClick("notes.txt").settle();
        app.key("mod-shift-o").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.dump()).contains("No language server for");
        assertThat(port.log).isEmpty();
    }

    @Example
    void anAnswerForAnotherBarOrAnotherTextChangesNothing() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        var asked = app.state().code().symbols();
        var doc = app.state().doc().orElseThrow();
        var other = List.of(symbol("main.py", "stale", Lsp.SymbolKind.CLASS, "", 0, 0, 0));
        app.send(new Symbols.FileAnswer(asked.id() + 1, doc.id(), doc.text(), Result.ok(other)));
        app.send(new Symbols.FileAnswer(asked.id(), doc.id(), lotus.api.Rope.of("changed"), Result.ok(other)));
        app.send(new Symbols.FileAnswer(asked.id(), doc.id() + 1, doc.text(), Result.ok(other)));
        app.settle();
        assertThat(app.state().code().symbols()).isEqualTo(asked);
    }

    @Example
    void anAnswerAfterTheBarClosedOrReopenedChangesNothing() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        var first = app.state().code().symbols();
        var doc = app.state().doc().orElseThrow();
        var late = List.of(symbol("main.py", "late", Lsp.SymbolKind.CLASS, "", 0, 0, 0));
        app.key("escape").settle();
        app.send(new Symbols.FileAnswer(first.id(), doc.id(), doc.text(), Result.ok(late))).settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.state().code().symbols()).isEqualTo(first);
        app.key("mod-shift-o").settle();
        app.send(new Symbols.FileAnswer(first.id(), doc.id(), doc.text(), Result.ok(late))).settle();
        assertThat(names(app)).containsExactly("Greeter", "hello", "run");
    }

    @Example
    void whenTheTextChangesWhileTheBarIsOpenTheBarCloses() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
        app.send(Pad.Edit.of("# new first line\n" + MAIN)).settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
    }

    @Example
    void aFailingRequestSaysWhatFailedAndClosesTheBar() {
        var port = new Scripted();
        port.failing = true;
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.dump()).contains("Could not list the symbols").contains("server gone");
        port.failing = false;
        app.key("mod-shift-o").settle();
        assertThat(names(app)).containsExactly("Greeter", "hello", "run");
    }

    @Example
    void aFileWithNoSymbolsSaysSo() {
        var port = new Scripted();
        port.fileSymbols = List.of();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        assertThat(app.dump()).contains("No symbols in this file");
        app.type("zzz").frame().settle();
        assertThat(app.dump()).contains("No symbols in this file");
    }

    // ---- Go to Symbol in Project ---------------------------------------------------------------

    /** What the servers answer for any query: symbols of main.py and lib.py. */
    private List<Lsp.Symbol> projectAnswer() {
        return List.of(symbol("main.py", "Greeter", Lsp.SymbolKind.CLASS, "", 0, 6, 0),
                symbol("lib.py", "greet", Lsp.SymbolKind.FUNCTION, "lib", 0, 4, 0),
                symbol("lib.py", "runner", Lsp.SymbolKind.FUNCTION, "", 3, 4, 0));
    }

    private static Duration ms(int n) {
        return Duration.ofMillis(n);
    }

    @Example
    void theProjectKeyOpensABarThatAsksNothingAndShowsAHint() {
        var port = new Scripted();
        port.projectSymbols = projectAnswer();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
        assertThat(app.dump()).contains("Type a name to search the symbols of the project");
        app.type("  ").frame().advance(Symbols.PROJECT_REST).settle(); // blanks are no query
        assertThat(port.log).isEmpty();
    }

    @Example
    void severalQuickKeystrokesMakeOneRequestOnceTypingRests() {
        var port = new Scripted();
        port.projectSymbols = projectAnswer();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle();
        app.type("g").settle().advance(ms(100)).settle();
        app.type("r").settle().advance(ms(100)).settle(); // the rest after "g" passes with "gr" typed
        app.type("e").settle().advance(ms(150)).settle();
        assertThat(port.log).isEmpty();
        app.advance(ms(60)).settle();
        assertThat(port.log).containsExactly("workspace gre");
        assertThat(names(app)).containsExactly("Greeter", "greet", "runner");
    }

    @Example
    void textEditedBackToAnEarlierQueryAsksOnlyWhenItRestsAndNotTwice() {
        var port = new Scripted();
        port.projectSymbols = projectAnswer();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle();
        app.type("a").settle().advance(ms(100)).settle();
        app.type("b").settle().advance(ms(50)).settle();
        app.key("backspace").settle().advance(ms(100)).settle(); // 250 ms after "a", but only 100 after the last edit
        assertThat(port.log).isEmpty();
        app.advance(ms(100)).settle();
        assertThat(port.log).containsExactly("workspace a");
        app.type("b").settle().key("backspace").settle().advance(Symbols.PROJECT_REST).settle(); // "a" again: known
        assertThat(port.log).containsExactly("workspace a");
    }

    @Example
    void everyRowShowsKindNameContainerAndThePathUnderTheProject() {
        var port = new Scripted();
        port.projectSymbols = projectAnswer();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        var dump = app.dump();
        assertThat(dump).contains("\"Greeter\"").contains("\"greet\"").contains("\"lib\"")
                .contains("main.py:1").contains("lib.py:4");
        assertThat(dump).doesNotContain("text \"" + root);
        assertThat(dump).contains("3 symbols");
    }

    @Example
    void whileTheServersAnswerTheLastListStaysAndAFreshBarSaysItIsSearching() {
        var port = new Scripted();
        port.projectSymbols = projectAnswer();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("g").settle().advance(Symbols.PROJECT_REST).frame();
        assertThat(app.dump()).contains("Searching…");
        app.settle();
        app.type("r").settle().advance(Symbols.PROJECT_REST).frame();
        assertThat(app.state().code().symbols().load()).isInstanceOf(Symbols.Loading.class);
        assertThat(app.dump()).contains("\"Greeter\"").contains("Searching…"); // the old rows stay meanwhile
    }

    @Example
    void enterOrAClickOpensTheFileAtTheSymbolAndGoBackReturns() {
        var port = new Scripted();
        port.projectSymbols = projectAnswer();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        app.key("down").key("enter").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new TextRange(4, 9));
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
        app.key("mod-t").settle().type("run").settle().advance(Symbols.PROJECT_REST).settle();
        app.clickOn("runner").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        int runner = app.state().doc().orElseThrow().text().toString().indexOf("runner");
        assertThat(app.state().found()).contains(new TextRange(runner, runner + 6));
    }

    @Example
    void rowsAreCappedAtFiftyAndAnEmptiedFieldClearsTheList() {
        var port = new Scripted();
        var many = new ArrayList<Lsp.Symbol>();
        for (int i = 0; i < 80; i++) {
            many.add(symbol("lib.py", "item" + i, Lsp.SymbolKind.VARIABLE, "", 0, 0, 0));
        }
        port.projectSymbols = many;
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("item").settle().advance(Symbols.PROJECT_REST).settle();
        assertThat(names(app)).hasSize(Symbols.MAX_ROWS).startsWith("item0");
        app.key("backspace").key("backspace").key("backspace").key("backspace").settle();
        assertThat(names(app)).isEmpty();
        assertThat(app.dump()).contains("Type a name to search");
    }

    @Example
    void anAnswerForAnotherQueryOrBarChangesNothing() {
        var port = new Scripted();
        port.projectSymbols = projectAnswer();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        var shown = app.state().code().symbols();
        var late = Result.ok(List.of(symbol("lib.py", "late", Lsp.SymbolKind.CLASS, "", 0, 0, 0)));
        app.send(new Symbols.ProjectAnswer(shown.id(), "gr", late));
        app.send(new Symbols.ProjectAnswer(shown.id() - 1, "gre", late));
        app.settle();
        assertThat(app.state().code().symbols()).isEqualTo(shown);
        var m = app.state();
        var waiting = new Symbols.Picker(shown.id(), new Symbols.InProject(), "grex", shown.rev() + 1, 0,
                new Symbols.Loading("gre", List.of())); // the field moved on while "gre" was out
        var asked = m.code(m.code().symbols(waiting));
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, port);
        assertThat(Symbols.update(asked, new Symbols.ProjectAnswer(shown.id(), "gre", late), env).state()).isEqualTo(asked);
        app.key("escape").settle();
        app.send(new Symbols.ProjectAnswer(shown.id(), "gre", late)).settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.state().code().symbols()).isEqualTo(shown);
    }

    @Example
    void aFailingSearchSaysWhatFailedInTheListAndKeepsTheBarAndTheText() {
        var port = new Scripted();
        port.failing = true;
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
        assertThat(app.state().code().symbols().typed()).isEqualTo("gre");
        assertThat(app.dump()).contains("Could not search the symbols").contains("server gone");
        port.failing = false;
        port.projectSymbols = projectAnswer();
        app.type("e").settle().advance(Symbols.PROJECT_REST).settle();
        assertThat(names(app)).containsExactly("Greeter", "greet", "runner");
        assertThat(app.dump()).doesNotContain("Could not search the symbols");
    }

    // ---- stale rows, remembered Enter, clicks ----------------------------------------------------

    /** Query "gre" answers Greeter (main.py) and greet; any longer query answers the same names with lib.py first. */
    private Scripted twoAnswers() {
        var port = new Scripted();
        port.answer = q -> q.equals("gre") ? projectAnswer()
                : List.of(symbol("lib.py", "greet", Lsp.SymbolKind.FUNCTION, "lib", 0, 4, 0),
                        symbol("main.py", "Greeter", Lsp.SymbolKind.CLASS, "", 0, 6, 0));
        return port;
    }

    @Example
    void whenTheRowsAreNotForTheTextNowTypedTheStatusSaysSearchingAndEnterDoesNotJump() {
        var port = twoAnswers();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        assertThat(app.dump()).contains("3 symbols");
        app.key("down").frame(); // the second row, greet in lib.py, is chosen
        app.type("e").settle(); // the new answer is not here yet
        assertThat(app.dump()).contains("Searching…").doesNotContain("3 symbols");
        app.key("enter").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
    }

    @Example
    void enterBeforeTheAnswerIsRememberedAndGoesToTheFirstRowOfTheAnswerForTheCurrentText() {
        var port = twoAnswers();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        app.type("e").settle().key("enter").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
        app.advance(Symbols.PROJECT_REST).settle();
        assertThat(port.log).containsExactly("workspace gre", "workspace gree");
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py"); // the first row of "gree", not of "gre"
    }

    @Example
    void aRememberedEnterIsForgottenWhenTheTextChangesAgainOrTheBarCloses() {
        var port = twoAnswers();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        app.type("e").settle().key("enter").settle();
        app.type("e").settle().advance(Symbols.PROJECT_REST).settle(); // the text moved on: "gree" is no longer wanted
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
        assertThat(app.state().code().symbols().typed()).isEqualTo("greee");
        app.key("escape").settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        app.type("e").settle().key("enter").settle();
        app.key("escape").settle();
        app.advance(Symbols.PROJECT_REST).settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
    }

    @Example
    void aClickOnARowOfAnOldAnswerDoesNotJump() {
        var port = twoAnswers();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        app.type("e").settle();
        app.clickOn("runner").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
    }

    @Example
    void aClickJumpsToTheSymbolThatWasClickedEvenIfTheRowsChangedUnderneath() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        var asked = app.state().code().symbols();
        var doc = app.state().doc().orElseThrow();
        var clicked = asked.rows().get(2); // run, as drawn
        var replaced = List.of(symbol("main.py", "other", Lsp.SymbolKind.CLASS, "", 0, 0, 0),
                symbol("main.py", "more", Lsp.SymbolKind.CLASS, "", 1, 0, 0),
                symbol("main.py", "last", Lsp.SymbolKind.CLASS, "", 2, 0, 0));
        app.send(new Symbols.FileAnswer(asked.id(), doc.id(), doc.text(), Result.ok(replaced)));
        app.frame();
        assertThat(names(app)).containsExactly("other", "more", "last"); // what index 2 is now
        app.send(new Symbols.Pick(clicked)).settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        int run = MAIN.indexOf("run");
        assertThat(app.state().found()).contains(new TextRange(run, run + 3));
    }

    // ---- servers that are still starting ------------------------------------------------------

    @Example
    void anEmptyFileAnswerWhileTheServerStartsSaysItIsStarting() {
        var port = new Scripted();
        port.fileSymbols = List.of();
        var app = pad(port).doubleClick("main.py").settle();
        app.send(new Code.Event(Lsp.Status.starting("python", "pyright"))).settle();
        app.key("mod-shift-o").settle();
        assertThat(app.dump()).contains("starting").doesNotContain("No symbols in this file");
        app.send(new Code.Event(Lsp.Status.ready("python", "pyright"))).settle();
        assertThat(app.dump()).contains("No symbols in this file");
    }

    @Example
    void anEmptyProjectAnswerWhileAServerStartsSaysItIsStarting() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.send(new Code.Event(Lsp.Status.starting("python", "pyright"))).settle();
        app.key("mod-t").settle().type("gre").settle().advance(Symbols.PROJECT_REST).settle();
        assertThat(app.dump()).contains("starting").doesNotContain("No symbol matches");
        app.send(new Code.Event(Lsp.Status.ready("python", "pyright"))).settle();
        assertThat(app.dump()).contains("No symbol matches");
    }

    // ---- the window follows the chosen row -----------------------------------------------------

    @Example
    void theDrawnWindowOfTwelveRowsFollowsTheChosenRowDownAndUpAndWrapsRound() {
        var port = new Scripted();
        var many = new ArrayList<Lsp.Symbol>();
        for (int i = 0; i < 30; i++) {
            many.add(symbol("main.py", String.format("item%02d", i), Lsp.SymbolKind.VARIABLE, "", 0, 0, 0));
        }
        port.fileSymbols = many;
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-shift-o").settle();
        assertThat(drawn(app)).hasSize(Symbols.SHOWN).first().isEqualTo("item00");
        for (int chosen = 1; chosen < 30; chosen++) { // past the twelfth row the window moves with the chosen one
            app.key("down").frame();
            assertThat(app.state().code().symbols().selected()).isEqualTo(chosen);
            assertThat(drawn(app)).hasSize(Symbols.SHOWN).contains(String.format("item%02d", chosen))
                    .first().isEqualTo(String.format("item%02d", Math.max(0, chosen - Symbols.SHOWN + 1)));
        }
        app.key("down").frame(); // wraps round to the first row: the window goes back to the top
        assertThat(app.state().code().symbols().selected()).isZero();
        assertThat(drawn(app)).first().isEqualTo("item00");
        app.key("up").frame(); // and up from the first row to the last
        assertThat(app.state().code().symbols().selected()).isEqualTo(29);
        assertThat(drawn(app)).hasSize(Symbols.SHOWN).first().isEqualTo("item18");
        assertThat(drawn(app)).last().isEqualTo("item29");
        for (int chosen = 28; chosen >= 0; chosen--) {
            app.key("up").frame();
            assertThat(drawn(app)).contains(String.format("item%02d", chosen));
        }
    }

    /** The names of the rows drawn now, top to bottom. */
    private static List<String> drawn(Headless<Pad.Model, Pad.Msg> app) {
        var out = new ArrayList<String>();
        var matcher = java.util.regex.Pattern.compile("text \"(item\\d\\d)\"").matcher(app.dump());
        while (matcher.find()) {
            out.add(matcher.group(1));
        }
        return out;
    }

    @Example
    void withNoServerRunningANotificationSaysAFileMustBeOpenFirst() {
        var port = new Scripted();
        port.running = false;
        var app = pad(port).doubleClick("notes.txt").settle();
        app.key("mod-t").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.NONE);
        assertThat(app.dump()).contains("No language server running").contains("must be open first");
        assertThat(port.log).isEmpty();
    }

    @Example
    void bothPickersAreOnTheRightClickMenuAndTheMenuBar() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.rightClick(700, 400).settle(); // on the text
        assertThat(app.dump()).contains("Go to Symbol in File…").contains("Go to Symbol in Project…");
        app.clickOn("Go to Symbol in File…").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.SYMBOLS);
        assertThat(app.state().code().symbols().scope()).isInstanceOf(Symbols.InFile.class);
        var find = Lotuspad.MENUS.stream().filter(x -> x.title().equals("Find")).findFirst().orElseThrow();
        assertThat(find.items()).contains(new lotus.api.Menu.Command("Go to Symbol in File…", "mod-shift-o"),
                new lotus.api.Menu.Command("Go to Symbol in Project…", "mod-t"));
    }
}
