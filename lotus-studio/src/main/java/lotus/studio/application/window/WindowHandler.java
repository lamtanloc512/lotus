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
 * (closed when dragged well below its least width; the Agent view's sidebar has a width of its
 * own), the view switch, whose Agent side shows the Agent view with the agent's panel and whose
 * Editor side closes both, and the right-hand panel's button, which opens and closes the panel.
 */
@Singleton
public final class WindowHandler implements Handler<WindowMessage> {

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
          case WindowMessage.ShowAgent a -> s.agent(s.agent().view(true).beside(true));
          case WindowMessage.ShowEditor e -> s.agent(s.agent().view(false).beside(false));
          case WindowMessage.ToggleRight r -> s.agent(s.agent().beside(!s.agent().beside()));
          case WindowMessage.ResizeSidebar(var drag, var lead, var others) -> {
            int most = Sidebars.most(Sidebars.MAX, Sidebars.MIN, drag.within().width(), others);
            var fit = Sidebars.fit(drag.x() - lead, Sidebars.MIN, most);
            if (fit.isEmpty()) {
              yield s.sidebar(false);
            }
            yield s.agent().view()
                ? s.agent(s.agent().sidebar(fit.getAsInt())).sidebar(true)
                : s.sidebarWidth(fit.getAsInt()).sidebar(true);
          }
        });
  }
}
