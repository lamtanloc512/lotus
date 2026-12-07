package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * What is typed in the composer and not sent stays with its session: a session a bot starts, a new one, or showing
 * another and coming back never clears it.
 */
class ComposerDraftsTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("composer-drafts");
    }

    @AfterTry
    void clean() throws IOException {
        try (var files = Files.walk(root)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private Headless<Pad.Model, Pad.Msg> pad() {
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new CrewTest.Crewed());
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle()
                .send(new Harness.ShowView(Harness.View.AGENT)).settle();
    }

    /** The texts the editors on screen show, a line break between rows. */
    private static java.util.List<String> composer(Headless<Pad.Model, Pad.Msg> app) {
        return app.overlay().editors().values().stream().map(v -> String.join("\n",
                v.rows().stream().map(lotus.core.Interaction.Row::text).toList())).toList();
    }

    @Example
    void aSpawnedSessionANewOneAndSwitchingKeepWhatIsTyped() {
        var app = pad();
        app.type("Ship the feature").key("enter").settle();
        var main = app.state().harness().session().id();
        app.type("half a thought").settle();
        assertThat(app.state().harness().draft()).isEqualTo("half a thought");

        var answer = new CompletableFuture<String>();
        app.send(new Crews.Asked(new CrewDesk.Spawn(main, "reviewer", "Review", "Review HEAD", answer))).settle();
        assertThat(answer.join()).startsWith("Started session");
        assertThat(app.state().harness().session().id()).isEqualTo(main);
        assertThat(app.state().harness().draft()).as("a bot's session leaves it").isEqualTo("half a thought");
        assertThat(composer(app)).contains("half a thought");
        app.type(", finished").settle();
        assertThat(app.state().harness().draft()).isEqualTo("half a thought, finished");

        app.send(new Harness.NewSession()).settle();
        assertThat(app.state().harness().draft()).as("a new session starts empty").isEmpty();
        app.type("in the new one").settle();
        int fresh = app.state().harness().current();

        int first = app.state().harness().sessions().indexOf(app.state().harness().byId(main).orElseThrow());
        app.send(new Harness.PickSession(first)).settle();
        assertThat(app.state().harness().draft()).isEqualTo("half a thought, finished");
        assertThat(composer(app)).contains("half a thought, finished");
        app.send(new Harness.PickSession(fresh)).settle();
        assertThat(composer(app)).contains("in the new one");
    }
}
