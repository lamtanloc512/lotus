package lotus.studio.application.window;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Cmd;
import lotus.api.Drag;
import lotus.api.Platform;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.window.Sidebars;
import lotus.studio.domain.window.WindowMessage;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/**
 * The title bar's own buttons: the sidebar toggles and toggling twice gives it back; the Agent view
 * and the right-hand panel say they are not here yet; Editor changes nothing; none asks for I/O.
 */
class WindowHandlerTest {

  private final WindowHandler handler = new WindowHandler();

  private static Studio start() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC);
  }

  @Property
  void togglingTheSidebarTwiceGivesItBack(@ForAll boolean shown) {
    var s = start().sidebar(shown);
    var once = handler.update(s, new WindowMessage.ToggleSidebar());
    assertThat(once.state().sidebar()).isEqualTo(!shown);
    assertThat(once.cmd()).isInstanceOf(Cmd.None.class);
    var twice = handler.update(once.state(), new WindowMessage.ToggleSidebar()).state();
    assertThat(twice).isEqualTo(s);
  }

  @Example
  void theSidebarIsShownAtLaunch() {
    assertThat(start().sidebar()).isTrue();
  }

  @Example
  void theViewSwitchOpensAndClosesTheAgentsPanel() {
    var s = start();
    assertThat(s.agent().beside()).isFalse();
    var opened = handler.update(s, new WindowMessage.ShowAgent());
    assertThat(opened.state().agent().beside()).isTrue();
    assertThat(opened.cmd()).isInstanceOf(Cmd.None.class);
    assertThat(handler.update(opened.state(), new WindowMessage.ShowEditor()).state().agent())
        .isEqualTo(s.agent());
  }

  @Example
  void theRightPanelsButtonTogglesTheAgentsPanel() {
    var s = start();
    var once = handler.update(s, new WindowMessage.ToggleRight()).state();
    assertThat(once.agent().beside()).isTrue();
    var twice = handler.update(once, new WindowMessage.ToggleRight()).state();
    assertThat(twice.agent().beside()).isFalse();
    assertThat(twice.agent()).isEqualTo(s.agent());
  }

  private static WindowMessage.ResizeSidebar dragTo(float x) {
    var within = new Drag.Room(0, 0, 1200, 800);
    return new WindowMessage.ResizeSidebar(
        new Drag(Drag.Phase.MOVE, 0, 0, x, 400, within), 48, 456);
  }

  /**
   * Dragging the splitter sets the width, held within the most the row leaves; well below the least
   * it closes the sidebar, and the same drag coming back opens it again.
   */
  @Example
  void theSplitterResizesClosesAndOpensTheSidebar() {
    var wider = handler.update(start(), dragTo(348));
    assertThat(wider.state().sidebarWidth()).isEqualTo(300);
    assertThat(wider.cmd()).isInstanceOf(Cmd.None.class);
    assertThat(handler.update(start(), dragTo(1100)).state().sidebarWidth()).isEqualTo(520);
    assertThat(handler.update(start(), dragTo(160)).state().sidebarWidth()).isEqualTo(Sidebars.MIN);
    var closed = handler.update(wider.state(), dragTo(80)).state();
    assertThat(closed.sidebar()).isFalse();
    assertThat(closed.sidebarWidth()).isEqualTo(300);
    var open = handler.update(closed, dragTo(298)).state();
    assertThat(open.sidebar()).isTrue();
    assertThat(open.sidebarWidth()).isEqualTo(250);
  }
}
