package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The Agent page's settings, headless: what the conversation and the composer show and do with each. */
class AgentSettingsTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("agent-settings");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> app() {
        return StepsFixtures.start(Theme.light(), TextMeasurer.monospace(), Size.of(1300, 1300), root, "go", 0);
    }

    private static Headless<Pad.Model, Pad.Msg> set(Headless<Pad.Model, Pad.Msg> app, String key, String value) {
        return app.send(new Settings.Set(key, value)).settle();
    }

    @Example
    void finishedEditsAndCommandsShowOpenWhenAsked() {
        var app = app();
        StepsFixtures.readme(app);
        assertThat(app.dump()).doesNotContain("# Lotus").doesNotContain("Copy[text=ls -la]");
        set(app, GitAiSettings.EXPAND_EDITS, "true");
        assertThat(app.dump()).contains("# Lotus").doesNotContain("Copy[text=ls -la]");
        set(app, GitAiSettings.EXPAND_COMMANDS, "true");
        assertThat(app.dump()).contains("onPress=Copy[text=ls -la]", "text \"README.md");
        app.send(new Harness.Flip(Chat.card(StepsFixtures.id(app), "c1"))).settle(); // a press still closes one
        assertThat(app.dump()).doesNotContain("Copy[text=ls -la]");
    }

    @Example
    void thinkingShowsAsTheSettingSays() {
        var app = app();
        StepsFixtures.emit(app, new AgentEvent.Thinking("t0", "first line\nsecond line\nthird line"),
                new AgentEvent.Text("b", "Done."), new AgentEvent.Finished("", false));
        assertThat(app.dump()).as("closed once it is not the newest").doesNotContain("first line\nsecond line");
        set(app, GitAiSettings.THINKING, "expanded");
        assertThat(app.dump()).contains("first line\nsecond line\nthird line");
        set(app, GitAiSettings.THINKING, "collapsed");
        assertThat(app.dump()).doesNotContain("first line\nsecond line");
    }

    @Example
    void theNewestTurnSaysHowLongItTook() {
        var app = app();
        StepsFixtures.emit(app, new AgentEvent.Text("b", "Done."), new AgentEvent.Finished("", false));
        app.advance(Harness.SECOND).settle();
        assertThat(app.dump()).doesNotContain("text \"Took ");
        set(app, GitAiSettings.TURN_STATS, "true");
        assertThat(app.dump()).contains("text \"Took 0s\"");
    }

    @Example
    void theComposerSendsWithTheCommandKeyWhenAsked() {
        var app = app();
        StepsFixtures.emit(app, new AgentEvent.Finished("", false));
        set(app, GitAiSettings.MODIFIER_SENDS, "true");
        int before = app.state().harness().session().items().size();
        app.type("one").key("enter").type("two").settle();
        assertThat(app.state().harness().draft()).isEqualTo("one\ntwo");
        assertThat(app.state().harness().session().items()).hasSize(before);
        app.key("mod-enter").settle();
        assertThat(app.state().harness().draft()).isEmpty();
        assertThat(app.state().harness().session().items().getLast()).isEqualTo(new Session.User("one\ntwo"));
    }

    @Example
    void aSessionNotShownTellsWhenItEndsUnlessToldNever() {
        var app = app();
        var first = StepsFixtures.id(app);
        app.send(new Harness.NewSession()).settle();
        app.send(new Harness.Event(first, new AgentEvent.Finished("", false))).settle();
        assertThat(app.state().toasts().shown()).anySatisfy(t -> {
            assertThat(t.title()).isEqualTo("Session finished");
            assertThat(t.action()).isPresent();
        });
        var quiet = app();
        set(quiet, GitAiSettings.NOTIFY, "never");
        var other = StepsFixtures.id(quiet);
        quiet.send(new Harness.NewSession()).settle();
        quiet.send(new Harness.Event(other, new AgentEvent.Finished("", false))).settle();
        assertThat(quiet.state().toasts().shown()).noneMatch(t -> t.title().equals("Session finished"));
        var shown = app();
        StepsFixtures.emit(shown, new AgentEvent.Finished("", false));
        assertThat(shown.state().toasts().shown()).as("the session on screen says nothing")
                .noneMatch(t -> t.title().equals("Session finished"));
    }

    @Example
    void aFullContextIsSummedUpOnlyWhileAutoCompactIsOn() {
        for (var on : java.util.List.of(true, false)) {
            var asked = new java.util.concurrent.atomic.AtomicInteger();
            var port = new WorkingStatusTest.IdleAgent() {
                @Override
                public String summarize(Path folder, String prompt) {
                    asked.incrementAndGet();
                    return "The summary.";
                }
            };
            var env = new Pad.Env(() -> { }, java.util.Optional::empty, p -> { }, port);
            var base = Lotuspad.program(root, Theme.light(), java.util.Optional.empty(), env, PadView.Chrome.PLAIN);
            var init = base.init();
            var h = init.harness();
            var session = h.session().ask("go");
            var program = new lotus.api.Program<>(init.harness(h.put(session)), base.initCmd(), base.view(), base.update());
            var app = Headless.start(program, Size.of(1300, 1300), TextMeasurer.monospace(), lotus.api.Platform.MAC, true)
                    .settle();
            set(app, GitAiSettings.AUTO_COMPACT, String.valueOf(on));
            StepsFixtures.emit(app, new AgentEvent.Usage(190_000, 0, 100, 200_000), new AgentEvent.Text("b", "Done."),
                    new AgentEvent.Finished("", false));
            assertThat(asked.get()).as("auto compact " + on).isEqualTo(on ? 1 : 0);
        }
    }

    @Example
    void theEmptyComposerIsAsTallAsItsLeastLines() {
        var app = app();
        var one = app.dump();
        set(app, GitAiSettings.MIN_LINES, "4");
        assertThat(app.dump()).isNotEqualTo(one);
        float four = lines(app);
        assertThat(four).isEqualTo(4 * lines(set(app, GitAiSettings.MIN_LINES, "1")));
    }

    /** The composer editor's height in the dump, as laid out. */
    private static float lines(Headless<Pad.Model, Pad.Msg> app) {
        var row = app.dump().lines().filter(l -> l.contains("editor") && l.contains("composer-text")).findFirst()
                .orElseThrow();
        var m = java.util.regex.Pattern.compile("x(\\d+(\\.\\d+)?)\\]").matcher(row);
        assertThat(m.find()).as(row).isTrue();
        return Float.parseFloat(m.group(1)) - 4;
    }
}
