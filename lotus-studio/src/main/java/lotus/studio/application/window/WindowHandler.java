package lotus.studio.application.window;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Panels;
import lotus.studio.domain.window.Sidebars;
import lotus.studio.domain.window.WindowMessage;

/**
 * The title bar's own buttons and the sidebar's splitter: the sidebar shown, hidden or resized
 * (closed when dragged well below its least width; the Agent view's sidebar has a width of its
 * own), the view switch between the Agent view and the Editor view, each of which keeps its own
 * right-hand panel open or shut as it was left (the overview in the Agent view, the agent's panel
 * beside the editor in the Editor view), and the right-hand panel's button, which opens and closes
 * the panel of the view shown, and its splitter, which resizes it (each view's panel keeps its own
 * width, {@link Panels}) or, dragged well below its least width, closes it.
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
          case WindowMessage.ShowAgent a -> s.agent(s.agent().view(true));
          case WindowMessage.ShowEditor e -> s.agent(s.agent().view(false));
          case WindowMessage.ToggleRight r -> right(s, !s.agent().rightShown());
          case WindowMessage.ShowRight r -> right(s, true);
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
          case WindowMessage.ResizeRight(var drag, var trail, var others) -> {
            var row = drag.within();
            if (row.width() <= 0) {
              yield s;
            }
            int most = Sidebars.most(Panels.MAX, Panels.MIN, row.width(), others);
            var fit = Sidebars.fit(row.x() + row.width() - trail - drag.x(), Panels.MIN, most);
            if (fit.isEmpty()) {
              yield right(s, false);
            }
            var a = s.agent();
            yield right(s.agent(a.panels(a.panels().of(a.view(), fit.getAsInt()))), true);
          }
        });
  }

  /** The view shown's right-hand panel {@code shown} or closed. */
  private static Studio right(Studio s, boolean shown) {
    var a = s.agent();
    return s.agent(a.view() ? a.right(shown) : a.beside(shown));
  }
}
