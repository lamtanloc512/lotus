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

/**
 * Go to Definition into a library, headless: a server that names a place outside the project (as a port does once it has
 * made the read-only copy) opens a tab that cannot be changed, Go Back and Forward cross it, and a place the server
 * cannot show says so and leaves the page as it was.
 */
class LibraryTabTest {

    private static final String STRING = "jdt://contents/java.base/java.lang/String.class?=app/x";
    private static final String OBJECT = "jdt://contents/java.base/java.lang/Object.class?=app/x";
    private static final String STRING_SOURCE = "package java.lang;\npublic final class String extends Object {\n}\n";
    private static final String OBJECT_SOURCE = "package java.lang;\npublic class Object {\n}\n";

    private Path root;
    private Path home;
    private LibraryStore store;

    @BeforeTry
    void folders() throws IOException {
        root = Files.createTempDirectory("library-tab").toRealPath();
        home = Files.createTempDirectory("library-home").toRealPath();
        store = new LibraryStore(home);
        Files.writeString(root.resolve("Main.java"), "class Main {\n    String s;\n}\n");
    }

    @AfterTry
    void clean() throws IOException {
        for (var dir : List.of(root, home)) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** A port that answers definition with the copy of a library place, as {@code LspClients} does. */
    final class Port implements LanguagePort {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        String next = STRING;
        boolean failing;

        @Override
        public Optional<String> language(Path file) {
            return file.toString().endsWith(".java") ? Optional.of("java") : Optional.empty();
        }

        @Override
        public void open(Path r, Path file, String text, long seq) {
            log.add("open " + file.getFileName());
        }

        @Override
        public void change(Path r, Path file, lotus.api.Rope text, long seq) {
            log.add("change " + file.getFileName());
        }

        @Override
        public void save(Path file, long seq) {
            log.add("save " + file.getFileName());
        }

        @Override
        public void close(Path file, long seq) {
            log.add("close " + file.getFileName());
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
        public List<Lsp.Location> definition(Path file, Lsp.Pos at) throws IOException {
            log.add("definition " + file.getFileName());
            if (failing) {
                throw new IOException("no source for " + next);
            }
            var copy = switch (next) {
                case STRING -> store.keep("java", STRING, STRING_SOURCE);
                default -> store.keep("java", OBJECT, OBJECT_SOURCE);
            };
            return List.of(new Lsp.Location(copy, new Lsp.Span(new Lsp.Pos(1, 19), new Lsp.Pos(1, 25))));
        }

        @Override
        public List<Lsp.Edit> format(Path file, int tabSize, boolean spaces) {
            log.add("format " + file.getFileName());
            return List.of(new Lsp.Edit(new Lsp.Span(new Lsp.Pos(0, 0), new Lsp.Pos(0, 0)), "// formatted\n"));
        }

        @Override
        public void events(Consumer<Lsp.Event> emit) {
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad(Port port) {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, AgentPort.NONE, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, port);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    }

    private Headless<Pad.Model, Pad.Msg> inString(Port port) {
        var app = pad(port).doubleClick("Main.java").settle();
        app.key("f12").settle();
        return app;
    }

    @Example
    void definitionOpensTheLibrarySourceInAReadOnlyTabWithItsOrigin() {
        var port = new Port();
        var app = inString(port);
        var d = app.state().doc().orElseThrow();
        assertThat(d.name()).isEqualTo("String.java");
        assertThat(d.text().toString()).isEqualTo(STRING_SOURCE);
        assertThat(d.readOnly()).isTrue();
        assertThat(d.dirty()).isFalse();
        assertThat(d.title()).isEqualTo("String.java \u2014 java.base");
        assertThat(app.state().found()).contains(new lotus.api.TextRange(19 + 19, 19 + 25));
        var dump = app.dump();
        assertThat(dump).contains("String.java \u2014 java.base").contains("Read-only").contains("editor lines=3")
                .contains("readOnly");
        assertThat(port.log).contains("open Main.java", "definition Main.java", "open String.java");
    }

    @Example
    void typingPastingAndDeletingChangeNothingAndSavingSaysWhy() {
        var app = inString(new Port());
        app.key("cmd-down").type("x").key("enter").key("backspace").key("mod-x").key("mod-z").frame().settle();
        app.clipboard("pasted").key("mod-v").frame().settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo(STRING_SOURCE);
        app.key("mod-s").settle();
        assertThat(app.dump()).contains("is read-only");
        assertThat(Files.exists(app.state().doc().orElseThrow().path().orElseThrow())).isTrue();
        try {
            assertThat(Files.readString(app.state().doc().orElseThrow().path().orElseThrow())).isEqualTo(STRING_SOURCE);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Example
    void formattingAndReplacingAreRefusedToo() {
        var port = new Port();
        var app = inString(port);
        port.log.clear();
        app.send(new Code.Format()).settle();
        assertThat(port.log).doesNotContain("format String.java");
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo(STRING_SOURCE);
        assertThat(app.dump()).contains("is read-only");
    }

    @Example
    void theCaretMovesAndTheTextCanBeCopied() {
        var app = inString(new Port());
        app.key("cmd-down").key("mod-a").key("mod-c").frame().settle();
        assertThat(app.clipboard()).isEqualTo(STRING_SOURCE);
        assertThat(app.state().doc().orElseThrow().caret().index()).isEqualTo(STRING_SOURCE.length());
    }

    @Example
    void goBackAndForwardCrossLibraryTabs() {
        var port = new Port();
        var app = inString(port); // Main.java -> String.java
        port.next = OBJECT;
        app.key("f12").settle(); // inside String.java: -> Object.java
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Object.java");
        assertThat(app.state().doc().orElseThrow().readOnly()).isTrue();
        assertThat(port.log).contains("definition String.java");
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("String.java");
        app.key("ctrl-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Main.java");
        app.key("ctrl-shift-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("String.java");
        app.key("ctrl-shift-minus").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Object.java");
        assertThat(app.state().docs()).as("each place has one tab").hasSize(3);
    }

    @Example
    void closingALibraryTabTellsThePortAndTheProjectFileStaysEditable() {
        var port = new Port();
        var app = inString(port);
        app.key("mod-w").settle();
        assertThat(port.log).contains("close String.java");
        var main = app.state().doc().orElseThrow();
        assertThat(main.name()).isEqualTo("Main.java");
        assertThat(main.readOnly()).isFalse();
        app.key("cmd-down").type("x").frame().settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).endsWith("x");
    }

    @Example
    void aPlaceTheServerCannotShowIsAToastAndTheTabStays() {
        var port = new Port();
        port.failing = true;
        var app = pad(port).doubleClick("Main.java").settle();
        app.key("f12").settle();
        assertThat(app.state().doc().orElseThrow().name()).isEqualTo("Main.java");
        assertThat(app.dump()).contains("Go to definition failed").contains("no source for");
    }

    @Example
    void aFileThatIsNotACopyIsOrdinary() {
        var app = pad(new Port()).doubleClick("Main.java").settle();
        var d = app.state().doc().orElseThrow();
        assertThat(d.readOnly()).isFalse();
        assertThat(d.title()).isEqualTo("Main.java");
    }
}
