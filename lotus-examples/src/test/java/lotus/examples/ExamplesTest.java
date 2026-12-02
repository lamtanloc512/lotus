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

    private static final SkiaText TEXT = Gallery.auvyxText();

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
        assertThat(app.dump()).contains("text \"Ask Claude to change something…\"");
        app.press("search-latency").frame();
        assertThat(app.state().selected()).isEqualTo("search");
        assertThat(app.dump()).contains("text \"Needs review\"").contains("text \"Ask Codex to change something…\"");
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
}
