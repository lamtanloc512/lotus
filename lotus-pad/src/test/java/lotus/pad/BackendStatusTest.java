package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** What a silent or rate-limited backend says shows in the working line, and goes away with the next word or the end. */
class BackendStatusTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("backend-status");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> working() {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new WorkingStatusTest.IdleAgent());
        var base = Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN);
        var start = base.init();
        var h = start.harness();
        var s = h.session().ask("Fix the build");
        var running = start.harness(h.put(s).layout(h.layout().elapsed(s.id(), Optional.of(0))));
        var program = new Program<>(running, Cmd.batch(base.initCmd(),
                Cmd.after(Harness.SECOND, new Harness.Second(s.id(), 1))), base.view(), base.update());
        return Headless.start(program, Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC, true).settle();
    }

    private static String id(Headless<Pad.Model, Pad.Msg> app) {
        return app.state().harness().session().id();
    }

    private static void emit(Headless<Pad.Model, Pad.Msg> app, AgentEvent event) {
        app.send(new Harness.Event(id(app), event)).settle();
    }

    @Example
    void aWaitingStatusReplacesTheUsualWordsUntilTheBackendSpeaksAgain() {
        var app = working();
        assertThat(app.dump()).contains("text \"Waiting for the model…\"");
        emit(app, new AgentEvent.Status("Waiting for Codex… 45 s"));
        assertThat(app.dump()).contains("text \"Waiting for Codex… 45 s\"").doesNotContain("Waiting for the model");
        emit(app, new AgentEvent.Status("Rate limited, retrying in 8 s"));
        assertThat(app.dump()).contains("text \"Rate limited, retrying in 8 s\"");
        emit(app, new AgentEvent.Status(""));
        assertThat(app.dump()).contains("text \"Waiting for the model…\"").doesNotContain("Rate limited");
    }

    @Example
    void theStatusIsNeverKeptInTheTranscriptAndGoesWhenTheTurnEnds() {
        var app = working();
        var before = app.state().harness().session().items();
        emit(app, new AgentEvent.Status("Waiting for Codex… 45 s"));
        assertThat(app.state().harness().session().items()).isEqualTo(before);
        emit(app, new AgentEvent.Finished("Codex said nothing for 10 min, so Lotuspad ended the turn.", false));
        assertThat(app.state().harness().session().busy()).isFalse();
        assertThat(app.state().harness().layout().status(id(app))).isEmpty();
        assertThat(app.dump()).contains("Codex said nothing for 10 min").doesNotContain("Waiting for Codex");
    }

    @Example
    void aStatusForASessionThatIsNotWorkingIsIgnored() {
        var app = working();
        emit(app, new AgentEvent.Finished("", false));
        emit(app, new AgentEvent.Status("Waiting for Codex… 45 s"));
        assertThat(app.state().harness().layout().status(id(app))).isEmpty();
        assertThat(app.state().harness().session().phase()).isEqualTo(Session.Phase.IDLE);
    }
}
