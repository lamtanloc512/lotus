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
    final class Scripted implements LanguagePort {
        final List<String> asks = new ArrayList<>();
        List<Lsp.Location> declarations = List.of();
        List<Lsp.Call> incoming = List.of();
        List<Lsp.Call> outgoing = List.of();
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

    private Headless<Pad.Model, Pad.Msg> pad(Scripted port) {
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env(port), PadView.Chrome.PLAIN),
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
}
