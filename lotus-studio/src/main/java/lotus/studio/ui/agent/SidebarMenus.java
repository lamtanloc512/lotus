package lotus.studio.ui.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.kit.Icons;
import lotus.kit.MenuEntry;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.SessionRows;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;

/**
 * The menus of the Agent view's sidebar (ADR 0124): a session row's (Rename or Open, Pin, Copy
 * Session ID, Delete with an alert), the filter menu, and the Bots place's. Picking a row closes the
 * menu ({@link MenuMessage.Pick}). Pure view.
 */
public final class SidebarMenus {

  private SidebarMenus() {}

  /** What deleting a session takes and leaves. */
  static final String DELETE_SAYS =
      "Its conversation and what the agent remembers of it are deleted; the files it changed stay"
          + " as they are.";

  /**
   * The menu of a session's row: Rename for one open in this run, else Open; Pin or Unpin; Copy
   * Session ID; Delete, which asks first, disabled while the session works.
   */
  public static List<MenuEntry<Message>> row(Studio s, ContextMenu.SidebarRow r) {
    var out = new ArrayList<MenuEntry<Message>>();
    boolean pinned = s.pickers().sidebar().pinned(r.id());
    var live = r.live() ? s.agent().find(r.id()) : Optional.<Session>empty();
    if (live.isPresent()) {
      out.add(item("Rename…", new AgentMessage.Rename(r.id())).icon(Icons.PENCIL));
    } else {
      out.add(item("Open", new AgentMessage.Reopen(r.id())).icon(Icons.HISTORY));
    }
    out.add(
        item(pinned ? "Unpin" : "Pin", new SidebarMessage.Pin(r.id(), !pinned)).icon(Icons.PIN));
    out.add(item("Copy Session ID", new SidebarMessage.CopyId(r.id())).icon(Icons.COPY));
    out.add(MenuEntry.separator());
    Message delete =
        live.isPresent() ? new AgentMessage.Close(r.id()) : new SidebarMessage.DeleteKept(r.id());
    var alert = new Panel.Alert("Delete this session?", DELETE_SAYS, "Delete", delete);
    out.add(
        item("Delete…", new PanelMessage.Ask(alert))
            .icon(Icons.TRASH)
            .destructive()
            .enabled(live.isEmpty() || !live.get().busy()));
    return out;
  }

  /** The filter menu: each filter, the chosen one checked. */
  public static List<MenuEntry<Message>> filter(Studio s) {
    var chosen = s.pickers().sidebar().filter();
    var out = new ArrayList<MenuEntry<Message>>();
    for (var f : SessionRows.Filter.values()) {
      out.add(item(f.label(), new SidebarMessage.SetFilter(f)).checked(f == chosen));
    }
    return out;
  }

  /** The Bots menu: New Bot, which waits for the bots to be built. */
  public static List<MenuEntry<Message>> bots() {
    return List.of(
        item("New Bot…", new MenuMessage.Close()).icon(Icons.PLUS).enabled(false));
  }

  private static MenuEntry.Item<Message> item(String label, Message message) {
    return MenuEntry.item(label, (Message) new MenuMessage.Pick(message));
  }
}
