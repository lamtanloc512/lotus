package lotus.examples;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.core.Headless;
import lotus.core.Size;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.render.Snapshot;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterContainer;

class ExamplesTest {

    private static final SkiaText TEXT = SkiaText.inter();

    @AfterContainer
    static void closeFonts() {
        TEXT.close();
    }

    @Example
    void counterButtonsCount() {
        var app = Headless.start(CounterApp.program(0), Size.of(560, 420), TEXT);
        app.press("+  More").frame().press("+  More").frame().press("−  Less").frame();
        assertThat(app.state().count()).isEqualTo(1);
        assertThat(app.dump()).contains("text \"1 press so far\"");
    }

    @Example
    void selectingAWorktreeOpensItAndStopMakesItIdle() {
        var app = Headless.start(AgentPanel.program(), Size.of(1200, 760), TEXT);
        assertThat(app.dump()).contains("text \"Ask Claude to change something…\"");
        app.press("search-latency").frame();
        assertThat(app.state().selected()).isEqualTo("search");
        assertThat(app.dump()).contains("text \"Needs review\"").contains("text \"Ask Codex to change something…\"");
        app.press("Stop").frame();
        assertThat(app.state().current().status()).isEqualTo(AgentPanel.Status.IDLE);
    }

    @Example
    void everyExampleRendersToAPng() {
        var counter = Headless.start(CounterApp.program(3), Size.of(560, 420), TEXT);
        var agents = Headless.start(AgentPanel.program(), Size.of(1200, 760), TEXT);
        assertThat(Snapshot.png(counter.measured(), TEXT, RenderOptions.light())).hasSizeGreaterThan(1_000);
        assertThat(Snapshot.png(agents.measured(), TEXT, RenderOptions.dark().scale(2))).hasSizeGreaterThan(10_000);
    }
}
