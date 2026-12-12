package lotus.studio.application.window;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Cmd;
import lotus.api.Drag;
import lotus.api.Platform;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.window.Sidebars;
import lotus.studio.domain.window.WindowMessage;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/**
 * The title bar's own buttons: the sidebar toggles and toggling twice gives it back; Agent shows
 * the Agent view with the agent's panel and Editor gives back what was; the Agent view's sidebar
 * has a width of its own; the caption buttons ask {@link WindowControl} and change nothing.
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
  void theViewSwitchShowsTheAgentViewAndBringsTheEditorBack() {
    var s = start();
    var opened = handler.update(s, new WindowMessage.ShowAgent());
    assertThat(opened.state().agent().view()).isTrue();
    assertThat(opened.state().agent().rightShown()).isFalse();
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

  /**
   * Each view keeps its own right-hand panel: the chat beside the editor stays open across a visit
   * to the Agent view, whose overview opens and shuts by itself, and comes back with the editor.
   */
  @Property
  void eachViewKeepsItsOwnRightPanel(@ForAll boolean beside, @ForAll boolean overview) {
    var s = start();
    if (beside) {
      s = handler.update(s, new WindowMessage.ToggleRight()).state();
    }
    var agent = handler.update(s, new WindowMessage.ShowAgent()).state();
    assertThat(agent.agent().rightShown()).isFalse();
    if (overview) {
      agent = handler.update(agent, new WindowMessage.ToggleRight()).state();
    }
    assertThat(agent.agent().right()).isEqualTo(overview);
    assertThat(agent.agent().beside()).isEqualTo(beside);
    var editor = handler.update(agent, new WindowMessage.ShowEditor()).state();
    assertThat(editor.agent().rightShown()).isEqualTo(beside);
    var back = handler.update(editor, new WindowMessage.ShowAgent()).state();
    assertThat(back.agent().rightShown()).isEqualTo(overview);
  }

  @Example
  void theCaptionButtonsAskTheWindowToMinimizeAndMaximize() {
    var s = start();
    var minimized = handler.update(s, new WindowMessage.Minimize());
    assertThat(minimized.state()).isEqualTo(s);
    assertThat(asks(minimized.cmd(), new WindowControl.Minimize())).isTrue();
    var maximized = handler.update(s, new WindowMessage.Maximize());
    assertThat(maximized.state()).isEqualTo(s);
    assertThat(asks(maximized.cmd(), new WindowControl.Maximize())).isTrue();
    var done = handler.update(s, new WindowMessage.Done());
    assertThat(done.state()).isEqualTo(s);
    assertThat(done.cmd()).isInstanceOf(Cmd.None.class);
  }

  /** Whether {@code cmd} asks {@code request}. */
  private static boolean asks(Cmd<Message> cmd, WindowControl request) {
    return cmd.leaves().stream()
        .anyMatch(leaf ->
            leaf instanceof Cmd.Perform<?, Message> p
                && p.work() instanceof Requests.Ask<?> a
                && a.request().equals(request));
  }

  @Example
  void theContextCountOpensTheOverview() {
    var agent = handler.update(start(), new WindowMessage.ShowAgent()).state();
    var shown = handler.update(agent, new WindowMessage.ShowRight()).state();
    assertThat(shown.agent().right()).isTrue();
    assertThat(handler.update(shown, new WindowMessage.ShowRight()).state()).isEqualTo(shown);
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

  /**
   * In the Agent view the splitter sizes the Agent view's own sidebar, which starts at {@link
   * Agent#SIDEBAR}, and leaves the Editor view's as it was.
   */
  @Example
  void theAgentViewsSidebarHasAWidthOfItsOwn() {
    var agent = handler.update(start(), new WindowMessage.ShowAgent()).state();
    assertThat(agent.agent().sidebar()).isEqualTo(Agent.SIDEBAR);
    var wider = handler.update(agent, dragTo(348)).state();
    assertThat(wider.agent().sidebar()).isEqualTo(300);
    assertThat(wider.sidebarWidth()).isEqualTo(start().sidebarWidth());
    var editor = handler.update(wider, new WindowMessage.ShowEditor()).state();
    assertThat(editor.agent().view()).isFalse();
    assertThat(handler.update(editor, dragTo(348)).state().agent().sidebar()).isEqualTo(300);
  }
}
