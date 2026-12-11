package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import java.util.HashSet;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.SessionSidebar;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.files.PanelMessage;

/**
 * The Agent view's sidebar (ADR 0124): its search and filter, pins, folds and the row under the
 * pointer; copying a session's id; deleting a session kept on disk and not open, whose file is
 * forgotten ({@link DeleteSession}); the pins a folder kept, and which session started which.
 */
@Singleton
public final class SidebarHandler implements Handler<SidebarMessage> {

  @Override
  public Class<SidebarMessage> owns() {
    return SidebarMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(DeleteSession.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, SidebarMessage msg) {
    var side = s.pickers().sidebar();
    return switch (msg) {
      case SidebarMessage.Search(var open) ->
          Next.of(with(s, side.searching(open, open ? side.query() : "")));
      case SidebarMessage.Query(var text) -> Next.of(with(s, side.searching(true, text)));
      case SidebarMessage.SetFilter(var filter) -> Next.of(with(s, side.filter(filter)));
      case SidebarMessage.Pin(var id, var on) -> Next.of(with(s, side.pin(id, on)));
      case SidebarMessage.Fold(var id) -> Next.of(with(s, side.fold(id)));
      case SidebarMessage.Hover(var key, var over) -> Next.of(with(s, side.hover(key, over)));
      case SidebarMessage.CopyId(var id) -> {
        var text =
            s.agent()
                .find(id)
                .map(found -> found.backend().id())
                .filter(backend -> !backend.isEmpty())
                .orElse(id);
        yield Next.of(s, Requests.send(new PanelMessage.Copy(text)));
      }
      case SidebarMessage.DeleteKept(var id) -> {
        var root = s.folder().root();
        yield Next.of(
            with(s, side.forgotten(id)),
            Requests.ask(new DeleteSession(root, id), r -> new AgentMessage.Forgotten(id, r)));
      }
      case SidebarMessage.Pins(var ids) -> Next.of(with(s, side.pins(new HashSet<>(ids))));
      case SidebarMessage.Spawned(var child, var parent) ->
          Next.of(with(s, side.spawned(child, parent)));
    };
  }

  private static Studio with(Studio s, SessionSidebar side) {
    var p = s.pickers();
    return side == p.sidebar() ? s : s.pickers(p.sidebar(side));
  }
}
