package lotus.studio.application.window;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.window.Sidebars;
import lotus.studio.domain.window.WindowMessage;

/**
 * The title bar's own buttons and the sidebar's splitter: the sidebar shown, hidden or resized
 * (closed when dragged well below its least width), and a notice for the Agent view and the
 * right-hand panel, which Studio does not have yet.
 */
@Singleton
public final class WindowHandler implements Handler<WindowMessage> {

  /** What the Agent side of the view switch says. */
  public static final String NO_AGENT = "The Agent view is not in Lotus Studio yet";

  /** What the right-hand panel's button says. */
  public static final String NO_RIGHT = "The right-hand panel comes with the Agent view";

  @Override
  public Class<WindowMessage> owns() {
    return WindowMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, WindowMessage msg) {
    return Next.of(
        switch (msg) {
          case WindowMessage.ToggleSidebar t -> s.sidebar(!s.sidebar());
          case WindowMessage.ShowAgent a -> s.notice(NO_AGENT);
          case WindowMessage.ShowEditor e -> s;
          case WindowMessage.ToggleRight r -> s.notice(NO_RIGHT);
          case WindowMessage.ResizeSidebar(var drag, var lead, var others) -> {
            int most = Sidebars.most(Sidebars.MAX, Sidebars.MIN, drag.within().width(), others);
            var fit = Sidebars.fit(drag.x() - lead, Sidebars.MIN, most);
            yield fit.isPresent() ? s.sidebarWidth(fit.getAsInt()).sidebar(true) : s.sidebar(false);
          }
        });
  }
}
