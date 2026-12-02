package lotus.examples;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.core.Headless;
import lotus.core.Size;
import lotus.kit.Theme;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterContainer;

class ExamplesTest {

    private static final SkiaText TEXT = Gallery.textFor(Theme.light());

    @AfterContainer
    static void closeFonts() {
        TEXT.close();
    }

    @Example
    void counterButtonsCount() {
        var app = Headless.start(CounterApp.program(0, Theme.light()), Size.of(560, 440), TEXT);
        app.press("More").frame().press("More").frame().press("Less").frame();
        assertThat(app.state().count()).isEqualTo(1);
        assertThat(app.state().presses()).isEqualTo(3);
        assertThat(app.dump()).contains("text \"3 presses so far\"");
    }

    @Example
    void selectingAWorktreeOpensItAndStopMakesItIdle() {
        var app = Headless.start(AgentPanel.program(Theme.dark()), Size.of(1200, 780), TEXT);
        assertThat(app.dump()).contains("placeholder=\"Ask Claude to change something…\"");
        app.press("search-latency").frame();
        assertThat(app.state().selected()).isEqualTo("search");
        assertThat(app.dump()).contains("text \"Needs review\"").contains("placeholder=\"Ask Codex to change something…\"");
        app.press("Stop").frame();
        assertThat(app.state().current().status()).isEqualTo(AgentPanel.Status.IDLE);
    }

    @Example
    void everyExampleRendersToAPng() {
        for (var theme : new Theme[] {Theme.light(), Theme.dark()}) {
            var counter = Headless.start(CounterApp.program(3, theme), Size.of(560, 440), TEXT);
            var agents = Headless.start(AgentPanel.program(theme), Size.of(1200, 780), TEXT);
            assertThat(Snapshot.png(counter.measured(), TEXT, Gallery.options(theme))).hasSizeGreaterThan(1_000);
            assertThat(Snapshot.png(agents.measured(), TEXT, Gallery.options(theme))).hasSizeGreaterThan(10_000);
        }
    }

    @Example
    void theComposerTypesSendsAndGetsAnAnswer() {
        var app = Headless.start(AgentPanel.program(Theme.light(), java.time.Duration.ZERO), Size.of(1200, 780), TEXT,
                lotus.api.Platform.MAC);
        assertThat(app.editing()).isPresent(); // autofocus
        app.type("Run the auth suite").frame();
        assertThat(app.state().current().draft()).isEqualTo("Run the auth suite");
        app.key("enter").frame();
        assertThat(app.state().current().draft()).isEmpty();
        assertThat(app.state().current().status()).isEqualTo(AgentPanel.Status.RUNNING);
        app.settle(); // the answer arrives from the command
        var lines = app.state().current().lines();
        assertThat(lines.get(lines.size() - 2).text()).isEqualTo("Run the auth suite");
        assertThat(lines.getLast().role()).isEqualTo(AgentPanel.Role.AGENT);
        assertThat(lines.getLast().text()).contains("Run the auth suite").contains("fix/auth-redirect");
        assertThat(app.state().current().status()).isEqualTo(AgentPanel.Status.WAITING);
        app.key("enter").frame(); // an empty draft sends nothing
        assertThat(app.state().current().lines()).hasSize(lines.size());
    }

    @Example
    void draftsBelongToTheirWorktreeAndShortcutsSwitch() {
        var app = Headless.start(AgentPanel.program(Theme.dark(), java.time.Duration.ZERO), Size.of(1200, 780), TEXT,
                lotus.api.Platform.MAC);
        app.type("half a thought").frame();
        app.key("alt-down").frame();
        assertThat(app.state().selected()).isEqualTo("search");
        assertThat(app.dump()).contains("input \"|\""); // search's own, empty draft
        app.key("alt-up").frame();
        assertThat(app.dump()).contains("input \"half a thought|\"");
        app.key("mod-period").frame();
        assertThat(app.state().current().status()).isEqualTo(AgentPanel.Status.IDLE);
    }

    @Example
    void theCounterCountsWithTheArrowKeys() {
        var app = Headless.start(CounterApp.program(0, Theme.light()), Size.of(560, 440), TEXT);
        app.key("up").frame().key("up").frame().key("down").frame();
        assertThat(app.state().count()).isEqualTo(1);
        app.key("tab").key("enter").frame(); // Tab reaches "Less", Enter presses it
        assertThat(app.state().count()).isZero();
        assertThat(app.overlay().ring()).isPresent();
    }
}
