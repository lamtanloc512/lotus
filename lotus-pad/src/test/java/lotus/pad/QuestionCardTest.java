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
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The agent's questions as a card in the conversation: the user picks, submits or skips, and the answers go back. */
class QuestionCardTest {

    static final String INPUT = """
            {"questions":[
              {"question":"Which database?","header":"Database","multiSelect":false,"options":[
                {"label":"Postgres","description":"Relational, with migrations"},
                {"label":"Redis","description":"In memory, fast"}]},
              {"question":"Which features?","header":"Features","multiSelect":true,"options":[
                {"label":"Auth","description":"Sign-in and sessions"},
                {"label":"Search","description":"Full text"},
                {"label":"Billing","description":""}]}]}""";

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("questions");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** Asks the two questions, then runs the call with the input it is answered with. */
    static final class Asker implements AgentPort {
        final List<Map<String, Boolean>> allowed = new ArrayList<>();
        final List<Map<String, String>> inputs = new ArrayList<>();

        @Override
        public List<lotus.agent.scope.Catalog.Entry> models(lotus.agent.scope.AgentSettings s) {
            return List.of();
        }

        @Override
        public void run(Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
            emit.accept(new AgentEvent.ToolCall("q1", Questions.TOOL, INPUT, ""));
            emit.accept(new AgentEvent.Approval("r1", List.of("q1")));
        }

        @Override
        public void answer(Path folder, String session, Map<String, Boolean> allowed, Session.Mode mode,
                           Consumer<AgentEvent> emit) {
            answer(folder, session, allowed, Map.of(), mode, emit);
        }

        @Override
        public void answer(Path folder, String session, Map<String, Boolean> allowed, Map<String, String> inputs,
                           Session.Mode mode, Consumer<AgentEvent> emit) {
            this.allowed.add(allowed);
            this.inputs.add(inputs);
            if (allowed.getOrDefault("q1", false)) {
                emit.accept(new AgentEvent.ToolCall("q1", Questions.TOOL, inputs.get("q1"), ""));
                emit.accept(new AgentEvent.ToolResult("q1", "answered", AgentEvent.Outcome.DONE));
            } else {
                emit.accept(new AgentEvent.ToolResult("q1", Questions.SKIPPED, AgentEvent.Outcome.DENIED));
            }
            emit.accept(new AgentEvent.Text("b1", "Thanks."));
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
            return "test";
        }

        @Override
        public String saveKey(String key) {
            return "";
        }
    }

    static Headless<Pad.Model, Pad.Msg> harness(Path root, AgentPort agent) {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, agent, p -> { }, Pad.Watcher.NONE,
                Pad.Shell.NONE, List::of, LanguagePort.NONE, SessionStore.NONE);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 900), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    @Example
    void theUserPicksAndTheAnswersGoBackWithTheQuestions() {
        var agent = new Asker();
        var app = harness(root, agent);
        app.type("Set it up").key("enter").settle();
        assertThat(app.state().harness().session().phase()).isEqualTo(Session.Phase.ASKING);
        assertThat(app.dump()).contains("The agent asks you 2 questions:").contains("text \"Which database?\"")
                .contains("text \"Database\"").contains("text \"Relational, with migrations\"")
                .contains("text \"Choose any\"").doesNotContain("The agent wants to:")
                .doesNotContain("Use AskUserQuestion");

        app.press(QuestionCard.SUBMIT).settle();
        assertThat(agent.allowed).isEmpty();

        app.press("Redis").settle().press("Search").settle().press("Auth").settle();
        app.press(QuestionCard.SUBMIT).settle();

        assertThat(agent.allowed).containsExactly(Map.of("q1", true));
        var sent = agent.inputs.getFirst().get("q1");
        assertThat(Questions.answers(sent)).containsExactly(Map.entry("Which database?", "Redis"),
                Map.entry("Which features?", "Auth, Search"));
        assertThat(Questions.parse(sent)).isEqualTo(Questions.parse(INPUT));
        assertThat(app.state().harness().session().phase()).isEqualTo(Session.Phase.IDLE);
        assertThat(app.state().harness().layout().chat().asks()).isEmpty();
        assertThat(app.dump()).doesNotContain("The agent asks you").contains("text \"Auth, Search\"")
                .contains("text \"Redis\"").contains("text \"Which features?\"");
    }

    @Example
    void theUsersOwnWordsAnswer() {
        var agent = new Asker();
        var app = harness(root, agent);
        app.type("Set it up").key("enter").settle();
        app.send(new Harness.Asking("q1", new QuestionCard.Typed(0, "SQLite"))).settle();
        app.press("Billing").settle().press(QuestionCard.SUBMIT).settle();
        assertThat(Questions.answers(agent.inputs.getFirst().get("q1")))
                .containsExactly(Map.entry("Which database?", "SQLite"), Map.entry("Which features?", "Billing"));
    }

    @Example
    void skippingDismissesTheQuestions() {
        var agent = new Asker();
        var app = harness(root, agent);
        app.type("Set it up").key("enter").settle();
        app.press(QuestionCard.SKIP).settle();
        assertThat(agent.allowed).containsExactly(Map.of("q1", false));
        assertThat(agent.inputs.getFirst()).isEmpty();
        assertThat(app.dump()).doesNotContain("The agent asks you").contains("text \"Skipped\"");
    }

    @Example
    void theKeysMoveChooseAndSubmitFromTheEmptyComposer() {
        var agent = new Asker();
        var app = harness(root, agent);
        app.type("Set it up").key("enter").settle();
        app.key("down").key("enter").settle();
        app.key("down").key("down").key("down").key("enter").settle();
        app.key("down").key("enter").settle().key("mod-enter").settle();
        assertThat(app.state().harness().draft()).isEmpty();
        assertThat(Questions.answers(agent.inputs.getFirst().get("q1")))
                .containsExactly(Map.entry("Which database?", "Redis"), Map.entry("Which features?", "Search, Billing"));
    }

    /** Clicks into the first "Other…" field, so the keys go to the card. */
    private static void intoTheCard(Headless<Pad.Model, Pad.Msg> app) {
        var field = app.dump().lines().filter(l -> l.contains("placeholder=\"Other…\"")).findFirst().orElseThrow();
        var box = field.substring(field.indexOf('[') + 1, field.indexOf(']')).split("[ ,x]");
        app.click(Float.parseFloat(box[0]) + 5, Float.parseFloat(box[1]) + 5).settle();
    }

    @Example
    void theFocusedRowIsTheOneCursorOnTheCard() {
        var agent = new Asker();
        var app = harness(root, agent);
        app.type("Set it up").key("enter").settle();
        intoTheCard(app);
        app.key("tab").settle();
        assertThat(app.dump().lines().filter(l -> l.startsWith("focus ")).findFirst().orElse("")).contains("key:q1:1");
        app.key("2").settle().key("space").settle();
        var card = card(app);
        assertThat(Questions.pick(card.picks(), 0).chosen()).isEmpty();
        assertThat(Questions.pick(card.picks(), 1).chosen()).containsExactlyInAnyOrder(0, 1);
    }

    @Example
    void spaceOnSubmitPressesSubmitAndTicksNothing() {
        var agent = new Asker();
        var app = harness(root, agent);
        app.type("Set it up").key("enter").settle();
        intoTheCard(app);
        for (int i = 0; i < 12 && app.dump().lines().filter(l -> l.startsWith("focus ")).noneMatch(l -> l.contains("submit")); i++) {
            app.key("tab").settle();
        }
        assertThat(app.dump().lines().filter(l -> l.startsWith("focus ")).findFirst().orElse("")).contains("submit");
        app.key("space").settle().key("2").settle();
        assertThat(card(app).picks()).allMatch(p -> p.chosen().isEmpty());
        assertThat(agent.allowed).isEmpty();
    }

    @Example
    void escapeInTheOwnWordsFieldDismissesNothing() {
        var agent = new Asker();
        var app = harness(root, agent);
        app.type("Set it up").key("enter").settle();
        intoTheCard(app);
        app.type("SQLite").settle().key("escape").settle();
        assertThat(app.state().harness().session().phase()).isEqualTo(Session.Phase.ASKING);
        assertThat(agent.allowed).isEmpty();
        assertThat(Questions.pick(card(app).picks(), 0).other()).isEqualTo("SQLite");
    }

    @Example
    void aComposerWithADraftKeepsItsKeys() {
        var agent = new Asker();
        var app = harness(root, agent);
        app.type("Set it up").key("enter").settle();
        app.type("x").settle().key("down").key("enter").settle();
        assertThat(app.state().harness().layout().chat().asks()).isEmpty();
        assertThat(app.state().harness().session().phase()).isEqualTo(Session.Phase.ASKING);
    }

    private static Session.Tool call(Session.ToolState state, String input, String output) {
        return new Session.Tool("q1", Questions.TOOL, input, "", state, output);
    }

    @Example
    void eachStateOfTheCallReadsAsWhatHappened() {
        var q = Questions.parse(INPUT).orElseThrow().questions().getFirst();
        var answered = Questions.parse(INPUT).orElseThrow().answered(INPUT,
                List.of(Questions.Pick.NONE.toggle(1, false), Questions.Pick.NONE.toggle(0, true)));
        assertThat(QuestionCard.shown(call(Session.ToolState.RUNNING, INPUT, ""), q).text()).isEqualTo(QuestionCard.WAITING);
        assertThat(QuestionCard.shown(call(Session.ToolState.RUNNING, answered, ""), q).text()).isEqualTo("Redis");
        assertThat(QuestionCard.shown(call(Session.ToolState.DONE, answered, "answered"), q).text()).isEqualTo("Redis");
        assertThat(QuestionCard.shown(call(Session.ToolState.DENIED, INPUT, Questions.SKIPPED), q).text())
                .isEqualTo(QuestionCard.SKIPPED);
        assertThat(QuestionCard.shown(call(Session.ToolState.DENIED, INPUT, "Stopped"), q).text())
                .isEqualTo(QuestionCard.NOT_ANSWERED);
        assertThat(QuestionCard.shown(call(Session.ToolState.FAILED, INPUT, "boom"), q).text())
                .isEqualTo(QuestionCard.NOT_ANSWERED);
    }

    /** Asks, and on an answer reports nothing more for now: what the card leaves behind at once. */
    static final class Slow implements AgentPort {
        @Override
        public List<lotus.agent.scope.Catalog.Entry> models(lotus.agent.scope.AgentSettings s) {
            return List.of();
        }

        @Override
        public void run(Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
            emit.accept(new AgentEvent.ToolCall("q1", Questions.TOOL, INPUT, ""));
            emit.accept(new AgentEvent.Approval("r1", List.of("q1")));
        }

        @Override
        public void answer(Path folder, String session, Map<String, Boolean> allowed, Session.Mode mode,
                           Consumer<AgentEvent> emit) {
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
            return "test";
        }

        @Override
        public String saveKey(String key) {
            return "";
        }
    }

    @Example
    void theAnswersShowAtOnceAfterSubmit() {
        var app = harness(root, new Slow());
        app.type("Set it up").key("enter").settle();
        app.press("Redis").settle().press("Auth").settle().press(QuestionCard.SUBMIT).settle();
        assertThat(app.dump()).doesNotContain("The agent asks you").contains("text \"Redis\"")
                .doesNotContain(QuestionCard.SKIPPED).doesNotContain(QuestionCard.WAITING);
    }

    @Example
    void aStoppedRunReadsNotAnswered() {
        var app = harness(root, new Slow());
        app.type("Set it up").key("enter").settle();
        app.send(new Harness.Event(app.state().harness().session().id(), new AgentEvent.Finished("", true))).settle();
        assertThat(app.dump()).doesNotContain("The agent asks you").contains(QuestionCard.NOT_ANSWERED)
                .doesNotContain("text \"" + QuestionCard.SKIPPED + "\"");
    }

    @Example
    void alwaysAllowSavesNoRuleForAQuestion() {
        var agent = new Asker();
        var app = harness(root, agent);
        app.type("Set it up").key("enter").settle();
        var before = app.state().prefs();
        app.send(new Harness.AnswerAlways()).settle();
        assertThat(agent.allowed).isEmpty();
        assertThat(app.state().prefs()).isEqualTo(before);
        app.press("Redis").settle().press("Auth").settle();
        app.send(new Harness.AnswerAlways()).settle();
        assertThat(agent.allowed).containsExactly(Map.of("q1", true));
        assertThat(app.state().prefs().agent().allowedCommands()).noneMatch(r -> r.contains(Questions.TOOL));
    }

    private static QuestionCard card(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().harness().layout().chat().ask(app.state().harness().session().id(), "q1");
    }

    @Example
    void whatWasPickedIsDroppedWhenTheRunStops() {
        var app = harness(root, new Slow());
        app.type("Set it up").key("enter").settle();
        app.press("Redis").settle();
        assertThat(app.state().harness().layout().chat().asks()).hasSize(1);
        app.send(new Harness.Event(app.state().harness().session().id(), new AgentEvent.Finished("", true))).settle();
        assertThat(app.state().harness().layout().chat().asks()).isEmpty();
    }

    @Example
    void whatWasPickedIsDroppedWithItsSession() {
        var card = QuestionCard.step(QuestionCard.NONE, Questions.parse(INPUT).orElseThrow(),
                new QuestionCard.Toggle(0, 1));
        var chat = Chat.EMPTY.ask("s1", "q1", card).ask("s2", "q1", card);
        assertThat(chat.forgotten("s1").asks()).containsOnlyKeys(Chat.card("s2", "q1"));
        assertThat(chat.settled("s2", java.util.Set.of()).asks()).containsOnlyKeys(Chat.card("s1", "q1"));
        assertThat(chat.settled("s2", java.util.Set.of("q1"))).isSameAs(chat);
    }

    @Example
    void aReaderHearsEachOptionAsARadioOrACheckboxWithItsState() {
        var app = harness(root, new Asker());
        app.type("Set it up").key("enter").settle();
        app.press("Redis").settle().press("Auth").settle();
        var nodes = app.access().nodes();
        assertThat(nodes).filteredOn(n -> n.role() == lotus.api.Role.RADIO && n.name().startsWith("Redis"))
                .singleElement().satisfies(n -> {
                    assertThat(n.name()).isEqualTo("Redis, In memory, fast");
                    assertThat(n.access().checked()).contains(lotus.api.Access.Checked.ON);
                });
        assertThat(nodes).filteredOn(n -> n.role() == lotus.api.Role.RADIO && n.name().startsWith("Postgres"))
                .singleElement().satisfies(n -> assertThat(n.access().checked()).contains(lotus.api.Access.Checked.OFF));
        assertThat(nodes).filteredOn(n -> n.role() == lotus.api.Role.CHECKBOX && n.name().startsWith("Auth"))
                .singleElement().satisfies(n -> assertThat(n.access().checked()).contains(lotus.api.Access.Checked.ON));
        assertThat(nodes).filteredOn(n -> n.role() == lotus.api.Role.CHECKBOX).hasSize(4);
    }

    @Example
    void returnTypedInTheSameFrameAsTextSendsTheText() {
        var app = harness(root, new Asker());
        app.type("Set it up").key("enter").settle();
        app.type("x").key("enter").settle();
        assertThat(card(app).picks()).allMatch(p -> p.chosen().isEmpty());
        assertThat(app.state().harness().draft()).isEmpty();
    }

    @Example
    void returnTypedInTheSameFrameBreaksTheLineWhenReturnBreaksLines() {
        var app = harness(root, new Asker());
        app.send(new Settings.Set(GitAiSettings.MODIFIER_SENDS, "true")).settle();
        app.type("Set it up").key("mod-enter").settle();
        assertThat(app.state().harness().session().phase()).isEqualTo(Session.Phase.ASKING);
        app.type("x").key("enter").settle();
        assertThat(app.state().harness().draft()).isEqualTo("x\n");
        assertThat(card(app).picks()).allMatch(p -> p.chosen().isEmpty());
    }

    @Example
    void anOwnWordsAnswerThatReadsLikeAStatusIsStillAnAnswer() {
        var q = Questions.parse(INPUT).orElseThrow();
        var input = q.answered(INPUT, List.of(Questions.Pick.NONE.typed("Skipped", q.questions().getFirst()),
                Questions.Pick.NONE.toggle(0, true)));
        var shown = QuestionCard.shown(call(Session.ToolState.DONE, input, "answered"), q.questions().getFirst());
        assertThat(shown.text()).isEqualTo("Skipped");
        assertThat(shown.given()).isTrue();
        assertThat(QuestionCard.shown(call(Session.ToolState.DENIED, INPUT, Questions.SKIPPED), q.questions().getFirst())
                .given()).isFalse();
    }
}
