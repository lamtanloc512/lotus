package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Rect;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** The window's title bar on a Mac: what stays put when the view changes. */
class TitleBarTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("title-bar").toRealPath();
    Files.writeString(root.resolve("README.md"), "# title\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> app() {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of);
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.MAC),
            Size.of(1200, 700),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private static Rect at(Headless<Pad.Model, Pad.Msg> app, String label) {
    return find(app.measured().root(), label).orElseThrow();
  }

  private static Optional<Rect> find(LayoutBox<Pad.Msg> box, String label) {
    if (box.content() instanceof Node.Text<Pad.Msg> t && t.content().equals(label)) {
      return Optional.of(box.bounds());
    }
    for (var c : box.children()) {
      var found = find(c, label);
      if (found.isPresent()) {
        return found;
      }
    }
    return Optional.empty();
  }

  @Example
  void theViewSwitchStaysInPlaceWhenTheViewChanges() {
    var app = app();
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    Rect agent = at(app, "Agent");
    Rect editor = at(app, "Editor");
    app.send(new Harness.ShowView(Harness.View.EDITOR)).settle();
    assertThat(at(app, "Agent")).isEqualTo(agent);
    assertThat(at(app, "Editor")).isEqualTo(editor);
  }
}
