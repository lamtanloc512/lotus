package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Ui;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The button that shows and hides the right-hand panel is in the window once, in every view and
 * with the panel open or closed.
 */
class PanelToggleTest {

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("panel-toggle");
  }

  @AfterTry
  void clean() throws IOException {
    Files.deleteIfExists(root);
  }

  private static int toggles(Node<Pad.Msg> node) {
    return switch (node) {
      case Node.Keyed<Pad.Msg> k -> toggles(k.node());
      case Node.Box<Pad.Msg> box ->
          (int)
                  box.handlers().stream()
                      .filter(h ->
                          h instanceof Handler.OnPress<Pad.Msg> p
                              && p.message() instanceof Harness.ToggleRight)
                      .count()
              + box.children().stream().mapToInt(PanelToggleTest::toggles).sum();
      default -> 0;
    };
  }

  private int buttons(PadView.Chrome chrome, Harness.View view, boolean panelOpen) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, AgentPort.NONE);
    var program = Lotuspad.program(root, Theme.light(), Optional.empty(), env, chrome);
    var app =
        Headless.start(program, Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC)
            .send(new Harness.ShowView(view))
            .settle();
    if (app.state().harness().layout().right() != panelOpen) {
      app = app.send(new Harness.ToggleRight()).settle();
    }
    assertThat(app.state().harness().layout().right()).isEqualTo(panelOpen);
    return toggles(program.view().render(app.state(), Ui.of()));
  }

  @Example
  void everyViewHasOneButtonInTheTitleBarAndOneInTheStatusBarInEveryChrome() {
    for (var chrome : PadView.Chrome.values()) {
      for (var view : Harness.View.values()) {
        for (boolean open : new boolean[] {false, true}) {
          assertThat(buttons(chrome, view, open))
              .as("%s, %s view, panel open: %s", chrome, view, open)
              .isEqualTo(2);
        }
      }
    }
  }
}
