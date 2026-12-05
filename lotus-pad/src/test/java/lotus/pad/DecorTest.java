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

/** Inlay hints and semantic tokens in the editor, headless, with a scripted server. */
class DecorTest {

    private static final String MAIN = "def greet(name):\n    return name\n\ngreet(\"x\")\n";

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("decor").toRealPath();
        Files.writeString(root.resolve("main.py"), MAIN);
        Files.writeString(root.resolve("notes.txt"), "plain\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** Answers main.py's hints and tokens; records each question. */
    static final class Scripted implements LanguagePort {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        volatile List<Lsp.Hint> hints = List.of(new Lsp.Hint(new Lsp.Pos(3, 6), "name:", Lsp.HintKind.PARAMETER,
                false, true));
        volatile List<Lsp.Token> tokens = List.of(new Lsp.Token(0, 4, 5, "function", List.of("definition")),
                new Lsp.Token(0, 10, 4, "parameter", List.of()), new Lsp.Token(1, 11, 4, "parameter", List.of()),
                new Lsp.Token(3, 0, 5, "function", List.of()));

        @Override
        public Optional<String> language(Path file) {
            var name = file.toString();
            return name.endsWith(".py") ? Optional.of("python") : name.endsWith(".java") ? Optional.of("java")
                    : Optional.empty();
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
        public List<Lsp.Hint> inlayHints(Path file, Lsp.Span span) {
            log.add("hints " + file.getFileName() + " " + span.end().line());
            return hints;
        }

        @Override
        public List<Lsp.Token> semanticTokens(Path file) {
            log.add("tokens " + file.getFileName());
            return tokens;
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
        return app.settle().advance(Decor.REST).settle();
    }

    private static String editorLine(Headless<Pad.Model, Pad.Msg> app) {
        return app.dump().lines().filter(l -> l.contains("editor") && l.contains("def greet")).findFirst()
                .orElse(app.dump().lines().filter(l -> l.contains("inlays=")).findFirst().orElse(""));
    }

    private static int doc(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().doc().orElseThrow().id();
    }

    @Example
    void theShownFileIsAskedOnceItRestsAndItsHintsAreDrawnInItsLines() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        assertThat(port.log).isEmpty(); // not before the text rests
        rest(app);
        assertThat(port.log).containsExactlyInAnyOrder("hints main.py 4", "tokens main.py");
        var entry = Decor.state(app.state()).of(doc(app)).orElseThrow();
        assertThat(entry.fresh()).isTrue();
        assertThat(entry.hints()).extracting(Decor.Placed::at).containsExactly(MAIN.indexOf("\"x\""));
        assertThat(entry.marks()).extracting(Decor.Mark::scope).containsExactly("entity.name.function",
                "variable.parameter", "variable.parameter", "entity.name.function");
        assertThat(app.dump()).contains("inlays=" + MAIN.indexOf("\"x\"") + ":\"name:\"", "paints=");
        rest(app);
        assertThat(port.log).hasSize(2); // nothing changed: nothing more is asked
    }

    @Example
    void anEditCarriesTheHintsWithTheTextUntilTheAnswerForTheNewTextComes() {
        var port = new Scripted();
        var app = pad(port).doubleClick("main.py").settle();
        rest(app);
        app.type("# ").settle(); // the caret is at the start: everything moves two characters on
        var moved = Decor.state(app.state()).of(doc(app)).orElseThrow();
        assertThat(moved.fresh()).isFalse();
        assertThat(moved.hints()).extracting(Decor.Placed::at).containsExactly(MAIN.indexOf("\"x\"") + 2);
        assertThat(moved.marks()).hasSize(4);
        assertThat(moved.marks().getFirst().start()).isEqualTo(4 + 2);
        port.hints = List.of();
        rest(app);
        assertThat(port.log).hasSize(4);
        assertThat(Decor.state(app.state()).of(doc(app)).orElseThrow().hints()).isEmpty();
        assertThat(app.dump()).doesNotContain("inlays=");
    }

    @Example
    void theSettingsChooseWhatIsDrawn() {
        var port = new Scripted();
        var m = pad(port).state();
        var entry = Decor.placed(lotus.api.Rope.of(MAIN), new Decor.Answer(port.hints, port.tokens));
        var syntax = m.colours(Theme.light());
        var ink = Theme.light().foreground();
        var on = Decor.drawn(entry, syntax, ink, "source.python", m.prefs());
        assertThat(on.inlays()).extracting(lotus.api.Inlay::text).containsExactly("name:");
        assertThat(Decor.drawn(entry, syntax, ink, "source.python", m.prefs())).isSameAs(on);
        var options = m.prefs().options();
        var noParameters = m.prefs().options(options.with("inlay_hints.show_parameter_hints", "false"));
        assertThat(Decor.drawn(entry, syntax, ink, "source.python", noParameters).inlays()).isEmpty();
        var off = m.prefs().options(options.with("inlay_hints.enabled", "false")
                .with("semantic_tokens.enabled", "false"));
        var none = Decor.drawn(entry, syntax, ink, "source.python", off);
        assertThat(none.inlays()).isEmpty();
        assertThat(none.paints().isEmpty()).isTrue();
    }

    @Example
    void aServersHintAndItsCapabilitiesReadAsLotuspadNeedsThem() {
        var h = new org.eclipse.lsp4j.InlayHint(new org.eclipse.lsp4j.Position(2, 7),
                org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(List.of(new org.eclipse.lsp4j.InlayHintLabelPart(": "),
                        new org.eclipse.lsp4j.InlayHintLabelPart("List<\nString>"))));
        h.setKind(org.eclipse.lsp4j.InlayHintKind.Type);
        h.setPaddingLeft(true);
        assertThat(LspClients.hint(h)).isEqualTo(new Lsp.Hint(new Lsp.Pos(2, 7), ": List< String>", Lsp.HintKind.TYPE,
                true, false));
        var text = LspClients.capabilities().getTextDocument();
        assertThat(text.getInlayHint()).isNotNull();
        assertThat(text.getSemanticTokens().getTokenTypes()).isEqualTo(Decor.TYPES);
        assertThat(text.getSemanticTokens().getRequests().getFull().getLeft()).isTrue();
    }

    @Example
    void aFileNoServerServesIsNotAsked() {
        var port = new Scripted();
        rest(pad(port).doubleClick("notes.txt").settle());
        assertThat(port.log).isEmpty();
    }
}
