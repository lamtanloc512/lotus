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
        boolean failing;

        @Override
        public Optional<String> language(Path file) {
            return file.toString().endsWith(".py") ? Optional.of("python") : Optional.empty();
        }

        @Override
        public void open(Path r, Path file, String text, long seq) {
            log.add("open " + file.getFileName());
        }

        @Override
        public void change(Path r, Path file, String text, long seq) {
            log.add("change " + text.length());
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

        @Override
        public Optional<String> hover(Path file, Lsp.Pos at) {
            return Optional.of("```python\n(module) os\n```");
        }

        @Override
        public List<Lsp.Location> definition(Path file, Lsp.Pos at) {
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
        public List<Lsp.Location> references(Path file, Lsp.Pos at) {
            return List.of(new Lsp.Location(root.resolve("lib.py"), new Lsp.Span(new Lsp.Pos(0, 4), new Lsp.Pos(0, 9))),
                    new Lsp.Location(file, new Lsp.Span(new Lsp.Pos(1, 0), new Lsp.Pos(1, 2))));
        }

        @Override
        public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
            return List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "# formatted\n"));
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
        assertThat(app.state().doc().orElseThrow().text()).isEqualTo("import os\nos.pathsep\n");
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
        assertThat(app.dump()).contains("text \"Problems\"").contains("is incomplete");
        app.send(new Code.Hovered(10, new lotus.api.Anchor(100, 100, 1200, 800, 0, 20))).settle();
        assertThat(app.state().code().popup()).containsInstanceOf(Code.Hover.class);
        assertThat(app.dump()).contains("is incomplete").contains("(module) os");
        app.send(new Code.Hovered(-1, new lotus.api.Anchor(0, 0, 1200, 800))).settle();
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
        app.key("mod-f12").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(17, 21));
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
        app.key("alt-f12").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(4, 9));
    }

    /** No answer says so, as Go to Definition does; a failing server says what failed, and nothing moves. */
    @Example
    void aMissingOrFailingAnswerIsSaidNotFollowed() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        app.key("mod-f12").settle();
        assertThat(app.dump()).contains("No implementation found");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
        port.failing = true;
        app.key("alt-f12").settle();
        assertThat(app.dump()).contains("Go to type definition failed").contains("server gone");
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
    }

    @Example
    void formattingAppliesTheServersEdits() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key("shift-alt-f").settle();
        assertThat(app.state().doc().orElseThrow().text()).startsWith("# formatted\nimport os");
    }

    /** References list each place with its line; picking one goes there, and Go Back comes back. */
    @Example
    void referencesListPlacesAndBackComesBack() {
        var app = pad(new Scripted()).doubleClick("main.py").settle();
        app.key("shift-f12").settle();
        assertThat(app.state().panel()).isEqualTo(Pad.Panel.REFERENCES);
        assertThat(app.dump()).contains("text \"def greet():\"").contains("text \"os.\"");
        app.press("def greet():").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("main.py");
        app.key("ctrl-shift-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("lib.py");
    }
}
