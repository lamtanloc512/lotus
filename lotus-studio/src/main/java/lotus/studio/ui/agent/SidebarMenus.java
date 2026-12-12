package lotus.studio.ui.agent;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.kit.Icons;
import lotus.kit.MenuEntry;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.History;
import lotus.studio.domain.agent.SessionAge;
import lotus.studio.domain.agent.SessionRows;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.bots.Bots;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;

/**
 * The menus of the Agent view's sidebar (ADR 0124): a session row's (Rename or Open, Pin, Copy
 * Session ID, Delete with an alert), the filter menu, and the Bots place's (the bots, then New
 * Bot); and History, beside the session tabs of the Editor view's agent panel. Picking a row closes
 * the menu ({@link MenuMessage.Pick}). Pure view.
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

  /**
   * History: the open sessions, newest first, each with what it does now and the shown one checked;
   * then the latest {@link History#SHOWN} the folder keeps and are not open, by the day they were
   * written in {@code zone}, each with its age, a pick opening it again; then New Session.
   */
  public static List<MenuEntry<Message>> history(Studio s, ZoneId zone) {
    var a = s.agent();
    var out = new ArrayList<MenuEntry<Message>>();
    out.add(MenuEntry.header("Sessions"));
    var shown = a.session().id();
    var open = a.sessions();
    for (int i = open.size() - 1; i >= 0; i--) {
      var session = open.get(i);
      var row =
          item(session.title(), new AgentMessage.Select(session.id()))
              .checked(session.id().equals(shown));
      var now = state(session);
      out.add(now.isEmpty() ? row : row.detail(now));
    }
    long clock = a.library().now();
    for (var day : History.earlier(a, zone, History.SHOWN)) {
      out.add(MenuEntry.separator());
      out.add(MenuEntry.header(day.heading()));
      for (var e : day.entries()) {
        var age = SessionAge.of(clock, e.at());
        var row = item(e.title(), new AgentMessage.Reopen(e.id()));
        out.add(age.isEmpty() ? row : row.detail(age));
      }
    }
    out.add(MenuEntry.separator());
    out.add(item("New Session", new AgentMessage.NewSession()).icon(Icons.PLUS));
    out.add(
        item("New Session in a Worktree", new AgentMessage.NewWorktreeSession())
            .icon(Icons.GIT_BRANCH)
            .detail("Its own branch and folder"));
    return out;
  }

  /** What session {@code s} does now, in a few words: working, waiting for you, its changes. */
  static String state(Session s) {
    return switch (s.phase()) {
      case RUNNING -> "Working";
      case ASKING -> "Waiting for you";
      case IDLE -> s.changes().isEmpty() ? "" : s.changes().size() + " changed";
    };
  }

  /**
   * The Bots menu (ADR 0076): each bot with what it runs on, a press opening it in its dialog (a
   * sparkle on one an agent proposed), then New Bot….
   */
  public static List<MenuEntry<Message>> bots(Studio s) {
    var out = new ArrayList<MenuEntry<Message>>();
    var bots = s.crew().state().bots();
    if (!bots.isEmpty()) {
      out.add(MenuEntry.header("Bots"));
      for (var b : bots) {
        out.add(
            item(b.name(), new BotsMessage.Open(b.id()))
                .icon(b.origin().isEmpty() ? Icons.BOT : Icons.SPARKLES)
                .detail(runsOn(b)));
      }
      out.add(MenuEntry.separator());
    }
    out.add(item("New Bot…", new BotsMessage.New()).icon(Icons.PLUS));
    return out;
  }

  /** What bot {@code b} runs on: its model, else its provider, and its effort. */
  public static String runsOn(Bots.Bot b) {
    return (b.model().isBlank() ? Access.name(b.provider()) : b.model())
        + " · "
        + AgentView.effortLabel(b.effort());
  }

  private static MenuEntry.Item<Message> item(String label, Message message) {
    return MenuEntry.item(label, (Message) new MenuMessage.Pick(message));
  }
}
