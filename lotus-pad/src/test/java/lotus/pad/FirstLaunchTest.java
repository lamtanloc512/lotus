package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionFiles;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lotuspad's first launch, on a folder never opened and with nothing kept yet, has one session: one
 * tab, and in the Agent view's sidebar one row (ADR 0124).
 */
class FirstLaunchTest {

  private Path root;
  private Path kept;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("first-project");
    kept = Files.createTempDirectory("first-home").resolve("sessions");
  }

  @AfterTry
  void clean() throws IOException {
    Files.deleteIfExists(root);
    Files.deleteIfExists(kept.getParent());
  }

  /** The sidebar rows that show a session of this run, in the laid-out frame. */
  private static long rows(Headless<Pad.Model, Pad.Msg> app) {
    return app.dump().lines().filter(l -> l.contains("key=session:")).count();
  }

  private void launch(PadView.Chrome chrome) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            new SessionFiles(kept, 1_700_000_000_000L, () -> 1_700_000_000_000L));
    var program = Lotuspad.program(root, Theme.light(), Optional.empty(), env, chrome);
    var app =
        Headless.start(program, Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC)
            .send(new Harness.ShowView(Harness.View.AGENT))
            .frame();
    for (var stage : List.of("before the first commands answer", "after they did")) {
      var h = app.state().harness();
      assertThat(h.sessions()).as(stage).hasSize(1);
      assertThat(h.layout().tabs()).as(stage).containsExactly("s1");
      assertThat(rows(app)).as(stage).isEqualTo(1);
      app.settle();
    }
  }

  @Example
  void aFirstLaunchHasOneSessionTab() {
    launch(PadView.Chrome.PLAIN);
  }

  @Example
  void aFirstLaunchWithADrawnTitleBarHasOneSessionTab() {
    launch(PadView.Chrome.MAC);
  }
}
