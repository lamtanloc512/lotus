package lotus.studio.application.window;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.Settings;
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
  void theAgentViewAndTheRightPanelSayTheyAreNotHereYet() {
    assertThat(handler.update(start(), new WindowMessage.ShowAgent()).state().notice())
        .isEqualTo(WindowHandler.NO_AGENT);
    assertThat(handler.update(start(), new WindowMessage.ToggleRight()).state().notice())
        .isEqualTo(WindowHandler.NO_RIGHT);
  }

  @Example
  void editorChangesNothing() {
    var s = start();
    var next = handler.update(s, new WindowMessage.ShowEditor());
    assertThat(next.state()).isEqualTo(s);
    assertThat(next.cmd()).isInstanceOf(Cmd.None.class);
  }
}
