package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Edit prediction: the rest of the line shown faintly after the caret, Tab to take it (task 6.6). */
class PredictTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("predict");
        Files.writeString(root.resolve("greet.py"), "");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** A model that always guesses the same. */
    static final class Guess implements AgentPort {
        @Override
        public java.util.List<lotus.agent.scope.Catalog.Entry> models(lotus.agent.scope.AgentSettings s) {
            return java.util.List.of();
        }

        final List<String> asked = new ArrayList<>();
        final String answer;

        Guess(String answer) {
            this.answer = answer;
        }

        @Override
        public String summarize(Path folder, String prompt) {
            asked.add(prompt);
            return answer;
        }

        @Override
        public void run(Path root, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
            emit.accept(new AgentEvent.Finished("", false));
        }

        @Override
        public void answer(Path root, String session, Map<String, Boolean> allowed, Session.Mode mode,
                           Consumer<AgentEvent> emit) {
            emit.accept(new AgentEvent.Finished("", false));
        }

        @Override
        public void stop(String session) {
        }

        @Override
        public boolean ready() {
            return true;
        }

        @Override
        public String model() {
            return "guess";
        }

        @Override
        public String saveKey(String key) {
            return "guess";
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad(AgentPort agent, boolean on) {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, agent);
        var app = Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
                .send(new Harness.ShowView(Harness.View.EDITOR)).settle();
        if (on) {
            app = app.send(new Settings.Show(Settings.Section.EDITOR)).send(new Settings.TogglePredict())
                    .key("escape").settle();
        }
        return app.press("greet.py").settle();
    }

    private static Headless<Pad.Model, Pad.Msg> rest(Headless<Pad.Model, Pad.Msg> app) {
        return app.settle().advance(Predict.REST.plusMillis(50)).settle();
    }

    @Example
    void aPauseAtTheEndOfALineShowsTheGuessAndTabTakesIt() {
        var model = new Guess("name):");
        var typed = pad(model, true).type("def greet(");
        var app = rest(typed);
        assertThat(model.asked).hasSize(1);
        assertThat(model.asked.getFirst()).contains("greet.py", "def greet(<caret/>");
        assertThat(app.dump()).contains("ghost=10:");
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("def greet(");

        app = app.key("tab").settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("def greet(name):");
        assertThat(app.state().doc().orElseThrow().caret().index()).isEqualTo(16);
        assertThat(app.dump()).doesNotContain("ghost=");
    }

    @Example
    void typingOnLeavesTheGuess() {
        var app = rest(pad(new Guess("name):"), true).type("def greet("));
        assertThat(app.dump()).contains("ghost=10:");
        app.type("x").settle();
        assertThat(app.dump()).as("the text it was made for is gone").doesNotContain("ghost=10:");
    }

    @Example
    void escapeDropsTheGuessAndTabIndentsAgain() {
        var app = rest(pad(new Guess("name):"), true).type("def greet("));
        app.key("escape").settle();
        assertThat(app.dump()).doesNotContain("ghost=");
        assertThat(app.state().doc().orElseThrow().text().toString()).isEqualTo("def greet(");
        app.key("tab").settle();
        assertThat(app.state().doc().orElseThrow().text().toString()).as("Tab indents again once the guess is gone")
                .isNotEqualTo("def greet(name):").startsWith("def greet(");
    }

    @Example
    void offTheModelIsNeverAsked() {
        var model = new Guess("name):");
        var app = rest(pad(model, false).type("def greet("));
        assertThat(model.asked).isEmpty();
        assertThat(app.dump()).doesNotContain("ghost=");
    }

    @Example
    void theSettingsKeepFilesAndCommentsFromTheModel() {
        var model = new Guess("x");
        var app = pad(model, true).send(new Settings.Set(GitAiSettings.PREDICT_GLOBS, "*.py")).settle();
        rest(app.type("def greet("));
        assertThat(model.asked).as("a file the globs name").isEmpty();
        app.send(new Settings.Set(GitAiSettings.PREDICT_GLOBS, "")).send(new Settings.Set(GitAiSettings.PREDICT_SCOPES,
                "comment")).settle();
        rest(app.type(" # why"));
        assertThat(model.asked).as("in a comment").isEmpty();
        rest(app.key("enter").type("x = 1"));
        assertThat(model.asked).hasSize(1);
    }

    @Example
    void inTheMiddleOfALineNothingIsAsked() {
        var model = new Guess("x");
        rest(pad(model, true).type("()").key("left"));
        rest(pad(model, true).type("    "));
        assertThat(model.asked).isEmpty();
    }

    // ---- laws ----------------------------------------------------------------------------------

    /** Law: what is shown is one line, whatever the model answers. */
    @Property(tries = 300)
    void theGuessIsOneLine(@ForAll String answer, @ForAll String text, @ForAll @IntRange(max = 40) int at) {
        int caret = Math.min(at, text.length());
        var g = Predict.clean(answer, text, caret);
        assertThat(g).doesNotContain("\n", "\r");
        assertThat(g).isEqualTo(g.stripTrailing());
    }

    /** Law: a model that begins the line again is read as if it had not. */
    @Property(tries = 300)
    void aRepeatedStartOfTheLineIsDropped(@ForAll("words") String typed, @ForAll("words") String rest) {
        net.jqwik.api.Assume.that(!rest.startsWith(typed)); // else stripping it twice is right
        var text = "x = 1\n    " + typed;
        int at = text.length();
        assertThat(Predict.clean(typed + rest, text, at)).isEqualTo(Predict.clean(rest, text, at));
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<String> words() {
        return net.jqwik.api.Arbitraries.strings().withCharRange('a', 'z').withChars('(', ')', '.', '_')
                .ofMinLength(1).ofMaxLength(10);
    }

    /** Law: text after the caret on its line, other than blanks, means no prediction. */
    @Property(tries = 300)
    void onlyTheEndOfALineIsPredicted(@ForAll String before, @ForAll("words") String after) {
        var text = before + after;
        assertThat(Predict.wanted(text, before.length())).isFalse();
    }

    /** Law: the prompt holds the caret once, between the text before it and the text after it. */
    @Property(tries = 200)
    void thePromptMarksTheCaret(@ForAll("words") String before, @ForAll("words") String after) {
        var p = Predict.prompt("a.py", before + after, before.length());
        assertThat(p).endsWith(before + "<caret/>" + after);
    }

    @Example
    void fencesAndBlankAnswersSayNothing() {
        assertThat(Predict.clean("```python\nname):\n```", "def f(", 6)).isEqualTo("name):");
        assertThat(Predict.clean("   \n", "def f(", 6)).isEmpty();
        assertThat(Predict.clean("def f(name):", "def f(", 6)).isEqualTo("name):");
        assertThat(Predict.wanted("def f(", 6)).isTrue();
        assertThat(Predict.wanted("  \n", 2)).isFalse();
    }
}
