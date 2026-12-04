package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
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

/** The outline page of the sidebar, headless, with a scripted server. */
class OutlineTest {

    private static final String MAIN = "class Greeter:\n    def hello(self):\n        pass\n    def run(self):\n        pass\n";

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("outline").toRealPath();
        Files.writeString(root.resolve("main.py"), MAIN);
        Files.writeString(root.resolve("notes.txt"), "plain\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Lsp.Symbol symbol(String name, Lsp.SymbolKind kind, int line, int from, int depth, int lastLine) {
        return new Lsp.Symbol(name, kind, "", new Lsp.Location(root.resolve("main.py"),
                new Lsp.Span(new Lsp.Pos(line, from), new Lsp.Pos(line, from + name.length()))), depth,
                new Lsp.Span(new Lsp.Pos(line, 0), new Lsp.Pos(lastLine, 12)));
    }

    /** Answers main.py's outline; records each question. */
    final class Scripted implements LanguagePort {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        volatile List<Lsp.Symbol> symbols = List.of(symbol("Greeter", Lsp.SymbolKind.CLASS, 0, 6, 0, 4),
                symbol("hello", Lsp.SymbolKind.FUNCTION, 1, 8, 1, 2), symbol("run", Lsp.SymbolKind.FUNCTION, 3, 8, 1, 4));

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
        public List<Lsp.Symbol> documentSymbols(Path file) {
            log.add("document " + file.getFileName());
            return symbols;
        }

        @Override
        public boolean running() {
            return true;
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
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private static Headless<Pad.Model, Pad.Msg> rest(Headless<Pad.Model, Pad.Msg> app) {
        return app.settle().advance(Outline.REST).settle();
    }

    @Example
    void theKeyShowsThePageWhichListsTheShownFilesSymbolsAsATree() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        assertThat(port.log).isEmpty(); // nothing is asked while the page is hidden
        app.key("mod-shift-b");
        rest(app);
        assertThat(StatusBar.page(app.state())).isEqualTo(Workspace.Page.OUTLINE);
        assertThat(port.log).containsExactly("document main.py");
        var dump = app.dump();
        assertThat(dump).contains("\"OUTLINE\"", "\"Greeter\"", "\"hello\"", "\"run\"");
        assertThat(dump.indexOf("\"Greeter\"")).isLessThan(dump.indexOf("\"hello\""));
        // nothing changed: nothing more is asked
        rest(app);
        assertThat(port.log).hasSize(1);
    }

    @Example
    void aPressGoesToTheSymbolAndTheCaretsSymbolIsLit() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        rest(app.send(new Outline.Show()));
        var run = port.symbols.get(2);
        app.send(new Outline.Go(run)).settle();
        var d = app.state().doc().orElseThrow();
        assertThat(Lsp.pos(d.text(), d.caret().index()).line()).isEqualTo(3);
        var symbols = Outline.state(app.state()).symbols(d.id());
        assertThat(Outline.current(symbols, Lsp.pos(d.text(), d.caret().index()))).contains(run);
    }

    @Example
    void anEditAsksAgainOnceTheTextRestsAndTheOldRowsStayMeanwhile() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        rest(app.send(new Outline.Show()));
        port.symbols = List.of(symbol("Greeter", Lsp.SymbolKind.CLASS, 0, 6, 0, 5));
        app.key("mod-end").type("x = 1\n").settle();
        int doc = app.state().doc().orElseThrow().id();
        assertThat(Outline.state(app.state()).symbols(doc)).hasSize(3); // the old rows, while the text rests
        rest(app);
        assertThat(port.log).hasSize(2);
        assertThat(Outline.state(app.state()).symbols(doc)).extracting(Lsp.Symbol::name).containsExactly("Greeter");
    }

    @Example
    void foldingHidesASymbolsChildren() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        rest(app.send(new Outline.Show()));
        int doc = app.state().doc().orElseThrow().id();
        var symbols = Outline.state(app.state()).symbols(doc);
        app.send(new Outline.Fold(Outline.key(symbols, 0))).settle();
        assertThat(app.dump()).contains("\"Greeter\"").doesNotContain("\"hello\"");
        app.send(new Outline.FoldAll(false)).settle();
        assertThat(app.dump()).contains("\"hello\"");
        app.send(new Outline.FoldAll(true)).settle();
        assertThat(app.dump()).doesNotContain("\"run\"");
    }

    @Example
    void aFileNoServerServesSaysSo() {
        var port = new Scripted();
        var app = pad(port).doubleClick("notes.txt").settle();
        rest(app.send(new Outline.Show()));
        assertThat(port.log).isEmpty();
        assertThat(app.dump()).contains("No language server serves notes.txt.");
    }

    @Example
    void anotherPageHidesTheOutline() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        rest(app.send(new Outline.Show()));
        app.send(new GitPanel.Show(false)).settle();
        assertThat(StatusBar.page(app.state())).isEqualTo(Workspace.Page.FILES);
        app.send(new ProjectSearch.Show()).settle();
        assertThat(Outline.state(app.state()).shown()).isFalse();
    }
}
