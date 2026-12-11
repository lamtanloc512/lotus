package lotus.studio.ui.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.SessionHeader;
import lotus.studio.domain.agent.Turns;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.pickers.PickerRules;

/**
 * The Agent view's header over the conversation (ADR 0124): a breadcrumb of the session and the
 * sub-agent shown in its place, with a switcher among its sub-agents; the session's mode; on the
 * right the tools it is given (the context ring and the + menu), the Environment popover and a "…"
 * menu; under it the tabs Chat, Trajectory and Statistics, each session keeping its own ({@link
 * SessionHeader}). Also the column under it ({@link #body}), which keeps each tab opened laid out
 * so it keeps its scroll, and the line in the composer's place while a sub-agent is shown. Pure
 * view.
 */
public final class SessionHeaderView {

  private SessionHeaderView() {}

  /** The header's first row's height and the tab row's, in spacing units. */
  private static final float BAR = 11, TABS = 9;

  /**
   * The header: the breadcrumb, the mode, {@code tools} (the context ring and the add button, where
   * they were), Environment and "…", over the tab row.
   */
  public static Node<Message> view(Studio studio, Kit<Message> k, List<Node<Message>> tools) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var a = studio.agent();
    var s = a.session();
    var r = a.header().of(s.id());
    var agent = r.agent().flatMap(id -> SessionHeader.agent(s, id));
    var parts = new ArrayList<Node<Message>>();
    if (agent.isEmpty()) {
      parts.add(
          k.text(s.title(), Type.SM)
              .color(look.ink())
              .fontWeight(FontWeight.MEDIUM)
              .maxLines(1)
              .giveUp(1));
    } else {
      parts.add(
          k.item(
                  Kit.Size.SM,
                  false,
                  List.of(k.text(s.title(), Type.SM).color(look.muted()).maxLines(1)))
              .onPress(new HeaderMessage.ShowRoot(s.id()))
              .tooltip("Back to the session")
              .giveUp(2)
              .clip());
      parts.add(k.text("/", Type.SM).color(t.border()));
      parts.add(
          k.text(SessionHeader.title(agent.get()), Type.SM)
              .color(look.ink())
              .fontWeight(FontWeight.MEDIUM)
              .maxLines(1)
              .giveUp(1));
    }
    if (SessionHeader.started(s)) {
      parts.add(
          k.iconMenuButton(
              Icons.CHEVRONS_UP_DOWN,
              at -> show(SessionHeader.Pop.SWITCHER, at),
              Kit.Size.XS,
              "Subagents"));
    }
    parts.add(
        k.item(
                Kit.Size.XS,
                false,
                List.of(
                    k.icon(AgentView.modeIcon(s.mode()), 13).color(look.muted()),
                    k.text(AgentView.modeName(s.mode()), Type.XS).color(look.muted()).noWrap()))
            .onPressAt(at -> (Message) new MenuMessage.Show(new ContextMenu.ModePick(), at))
            .tooltip("Mode"));
    parts.add(ui.spacer());
    parts.addAll(tools);
    parts.add(
        k.iconMenuButton(
            Icons.LIST,
            at -> show(SessionHeader.Pop.ENVIRONMENT, at),
            Kit.Size.SM,
            "Environment"));
    parts.add(
        k.iconMenuButton(
            Icons.ELLIPSIS, at -> show(SessionHeader.Pop.MORE, at), Kit.Size.SM, "More"));
    var bar =
        new Node.Box<>(Axis.ROW, List.copyOf(parts), Style.empty(), List.of())
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(BAR))
            .padding(Insets.symmetric(0, t.space(4)));
    return ui.column(bar, tabs(s.id(), r.tab(), k), ui.row().height(1).background(look.hairline()));
  }

  private static Message show(SessionHeader.Pop pop, Anchor at) {
    return new MenuMessage.Show(new ContextMenu.Header(pop), at);
  }

  /** The tab row: a label each, the shown one in the ink with the accent's line under it. */
  private static Node<Message> tabs(String session, SessionHeader.Tab shown, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var row = new ArrayList<Node.Keyed<Message>>();
    for (var tab : SessionHeader.Tab.values()) {
      boolean on = tab == shown;
      var label =
          k.text(tab.label(), Type.SM)
              .color(on ? look.ink() : look.muted())
              .fontWeight(on ? FontWeight.MEDIUM : FontWeight.REGULAR)
              .noWrap();
      var line = ui.row().height(2).radius(1);
      row.add(
          ui.column(
                  ui.column(ui.spacer(), label, ui.spacer()).grow(1),
                  on ? line.background(look.accent()) : line)
              .padding(Insets.symmetric(0, t.space(1)))
              .hover(Style.empty().color(look.ink()))
              .onPress(new HeaderMessage.ShowTab(session, tab))
              .access(Access.of(Role.TAB).label(tab.label()).selected(on))
              .key(tab.name()));
    }
    return ui.row(row)
        .gap(t.space(5))
        .height(t.space(TABS))
        .padding(Insets.symmetric(0, t.space(4)))
        .access(Access.of(Role.TAB_LIST).label("Read the session as"));
  }

  /**
   * The conversation's column under the header: the shown tab's content first, then each other tab
   * opened in this session, laid out but not drawn nor pressed, so it keeps its scroll; {@code
   * chat} is Chat's content.
   */
  public static Node<Message> body(Studio studio, Session s, Node<Message> chat, Kit<Message> k) {
    var r = studio.agent().header().of(s.id());
    var panes = new ArrayList<Node.Keyed<Message>>(SessionHeader.Tab.values().length);
    panes.add(pane(studio, r.tab(), chat, k).key(r.tab().name()));
    for (var tab : SessionHeader.Tab.values()) {
      if (tab != r.tab() && r.visited().contains(tab)) {
        panes.add(
            pane(studio, tab, chat, k)
                .opacity(0)
                .passThrough(true)
                .access(Access.empty().hidden(true))
                .key(tab.name()));
      }
    }
    return new Node.Box<>(Axis.STACK, List.copyOf(panes), Style.empty(), List.of())
        .grow(1)
        .height(0);
  }

  private static Node.Box<Message> pane(
      Studio studio, SessionHeader.Tab tab, Node<Message> chat, Kit<Message> k) {
    var content =
        switch (tab) {
          case CHAT -> chat;
          case TRAJECTORY -> TrajectoryView.view(studio, k);
          case STATISTICS -> StatisticsView.view(studio, k);
        };
    return k.ui().column(content).grow(1);
  }

  /**
   * In the composer's place while a sub-agent is shown: its conversation is read-only, and the way
   * back to the session's.
   */
  public static Node.Box<Message> readOnly(Session s, Session.SubAgent a, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    return ui.column(
            ui.row(
                    k.icon(Icons.EYE, 14).color(look.muted()),
                    k.text(a.label() + "'s own conversation, read-only", Type.SM)
                        .color(look.muted())
                        .maxLines(1)
                        .giveUp(1),
                    ui.spacer(),
                    k.button(
                        "Back to the session",
                        new HeaderMessage.ShowRoot(s.id()),
                        Kit.Variant.OUTLINE,
                        Kit.Size.SM))
                .gap(t.space(2))
                .align(Align.CENTER)
                .maxWidth(AgentView.COLUMN)
                .padding(Insets.symmetric(0, t.space(6))))
        .align(Align.CENTER)
        .padding(Insets.of(t.space(2), 0, t.space(4), 0));
  }

  /**
   * A sub-agent's mark: a spinner while it runs, a hand while it asks the user, a bubble while it
   * asks its parent, a check, a cross or a square when it ended.
   */
  static Node<Message> mark(Session.SubAgent a, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean asking = a.session().phase() == Session.Phase.ASKING;
    Node<Message> mark =
        switch (a.state()) {
          case RUNNING ->
              !asking ? k.spinner(14, t.info()) : k.icon(Icons.HAND, 14).color(t.warning());
          case WAITING -> k.icon(Icons.MESSAGE_SQUARE, 14).color(t.warning());
          case BACKGROUND -> k.spinner(14, t.info());
          case DONE -> k.icon(Icons.CHECK, 14).color(t.success());
          case FAILED -> k.icon(Icons.X, 14).color(t.destructive());
          case STOPPED -> k.icon(Icons.SQUARE, 12).color(t.mutedForeground());
        };
    return ui.row(
            List.of(
                ui.row(mark)
                    .align(Align.CENTER)
                    .enter(Motion.swap())
                    .exit(Motion.fadeOut())
                    .key(a.state().name() + (asking ? "-asking" : ""))))
        .align(Align.CENTER);
  }

  // ---- the popovers -----------------------------------------------------------------------------

  /** The popover {@code pop} at {@code at}. */
  public static Node<Message> layer(
      Studio studio, Anchor at, SessionHeader.Pop pop, Kit<Message> k) {
    return switch (pop) {
      case SWITCHER -> switcher(studio, at, k);
      case ENVIRONMENT -> environment(studio, at, k);
      case MORE -> k.contextMenu(at, close(), more(studio), Kit.MENU_WIDTH);
    };
  }

  /** The switcher's width and a row's height. */
  private static final float SWITCHER_WIDTH = 440, AGENT_ROW = 52;

  private static Node<Message> switcher(Studio studio, Anchor at, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var a = studio.agent();
    var s = a.session();
    var shown = a.header().of(s.id()).agent();
    var all = SessionHeader.all(s);
    var rows = new ArrayList<Node.Keyed<Message>>(all.size());
    for (var placed : all) {
      var sub = placed.agent();
      var numbers = new ArrayList<Node.Keyed<Message>>(2);
      var spent = SessionHeader.tokens(sub);
      if (!spent.isEmpty()) {
        numbers.add(k.text(spent, Type.XS).color(look.muted()).noWrap().key("tokens"));
      }
      if (sub.seconds() > 0) {
        numbers.add(
            k.text(Turns.clock(sub.seconds()), Type.XS)
                .color(look.muted())
                .noWrap()
                .key("time"));
      }
      boolean on = shown.filter(sub.id()::equals).isPresent();
      rows.add(
          ui.row(
                  ui.row().width(t.space(4) * placed.depth()),
                  mark(sub, k),
                  ui.column(
                          k.text(SessionHeader.title(sub), Type.SM).color(look.ink()).maxLines(1),
                          k.text(sub.label(), Type.XS).color(look.muted()).maxLines(1))
                      .gap(t.space(0.25f))
                      .grow(1)
                      .width(0),
                  ui.column(numbers).gap(t.space(0.25f)).align(Align.END),
                  k.slot(on ? k.icon(Icons.CHECK, 14).color(look.ink()) : ui.row()))
              .gap(t.space(2.5f))
              .align(Align.CENTER)
              .height(AGENT_ROW)
              .padding(Insets.symmetric(0, t.space(3)))
              .radius(t.radiusMd())
              .hover(Style.empty().background(k.hover()))
              .active(Style.empty().background(k.pressed()))
              .transition(Kit.COLORS)
              .onPress(pick(new HeaderMessage.ShowAgent(s.id(), sub.id())))
              .key(placed.path()));
    }
    if (rows.isEmpty()) {
      rows.add(
          ui.row(k.text("No subagents in this session", Type.SM).color(look.muted()))
              .align(Align.CENTER)
              .height(AGENT_ROW)
              .padding(Insets.symmetric(0, t.space(3)))
              .key("none"));
    }
    float pad = t.space(1.5f);
    float gap = t.space(0.5f);
    float height = rows.size() * AGENT_ROW + (rows.size() - 1) * gap + 2 * pad;
    return k.popover(at, SWITCHER_WIDTH, height, card(ui.column(rows).gap(gap), pad, k), close());
  }

  /** The Environment popover's width and its rows' height. */
  private static final float ENV_WIDTH = 400, ENV_ROW = 32, ENV_HEAD = 28;

  private static Node<Message> environment(Studio studio, Anchor at, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var s = studio.agent().session();
    var project = SessionHeader.project(studio);
    var home = studio.pickers().home();
    var rows = new ArrayList<Node.Keyed<Message>>();
    float height = 0;
    rows.add(head(k, "Environment", "").key("head"));
    height += ENV_HEAD;
    rows.add(
        line(
                k,
                Icons.FOLDER,
                List.of(
                    k.text(PickerRules.name(project), Type.SM)
                        .color(look.ink())
                        .maxLines(1)
                        .giveUp(1),
                    k.text("· " + where(project.getParent(), home), Type.SM)
                        .color(look.muted())
                        .maxLines(1)
                        .giveUp(2)))
            .key("project"));
    height += ENV_ROW;
    var branch = PickerRules.branch(studio);
    var root = studio.folder().root();
    if (branch.isPresent() && root.isPresent()) {
      boolean main = studio.pickers().owner().map(root.get()::equals).orElse(true);
      rows.add(
          line(
                  k,
                  Icons.GIT_BRANCH,
                  List.of(
                      k.text(branch.get(), Type.SM).color(look.ink()).maxLines(1).giveUp(1),
                      ui.spacer(),
                      k.text(main ? "Project directory" : "Worktree", Type.SM)
                          .color(look.muted())
                          .noWrap()))
              .tooltip("The session writes in " + root.get())
              .key("branch"));
      height += ENV_ROW;
    }
    var changed =
        studio
            .git()
            .repo()
            .map(r -> SessionHeader.changed(r.status()))
            .orElse(List.<SessionHeader.Changed>of());
    var lines = counts(s.changes());
    var said = new ArrayList<Node<Message>>();
    said.add(
        k.text(
                changed.isEmpty()
                    ? "No local changes"
                    : "Local changes · "
                        + changed.size()
                        + (changed.size() == 1 ? " file" : " files"),
                Type.SM)
            .color(changed.isEmpty() ? look.muted() : look.ink())
            .maxLines(1)
            .giveUp(1));
    said.add(ui.spacer());
    if (!changed.isEmpty() && lines[0] + lines[1] > 0) {
      said.add(k.text("+" + lines[0], Type.SM).color(t.success()).noWrap());
      said.add(k.text("−" + lines[1], Type.SM).color(t.destructive()).noWrap());
    }
    var changes = line(k, Icons.FILE_CODE, said);
    if (!changed.isEmpty()) {
      var first = changed.getFirst();
      changes =
          changes
              .radius(t.radiusMd())
              .hover(Style.empty().background(k.hover()))
              .active(Style.empty().background(k.pressed()))
              .transition(Kit.COLORS)
              .onPress(pick(new GitPageMessage.OpenDiff(first.path(), first.staged())))
              .tooltip("Review changes");
    }
    rows.add(changes.key("changes"));
    height += ENV_ROW;
    rows.add(k.separator().key("rule"));
    height += 1;
    var busy = new ArrayList<SessionHeader.Placed>();
    for (var placed : SessionHeader.all(s)) {
      if (SessionHeader.working(placed.agent())) {
        busy.add(placed);
      }
    }
    rows.add(
        head(k, "Subagents", busy.isEmpty() ? "" : busy.size() + " in progress").key("agents"));
    height += ENV_HEAD;
    if (busy.isEmpty()) {
      rows.add(
          ui.row(k.text("None at work", Type.SM).color(look.muted()))
              .align(Align.CENTER)
              .height(ENV_ROW)
              .padding(Insets.symmetric(0, t.space(2)))
              .key("idle"));
      height += ENV_ROW;
    }
    for (var placed : busy) {
      var sub = placed.agent();
      rows.add(
          line(
                  k,
                  mark(sub, k),
                  List.of(
                      k.text(SessionHeader.title(sub), Type.SM)
                          .color(look.ink())
                          .maxLines(1)
                          .giveUp(1),
                      ui.spacer(),
                      k.text(sub.seconds() == 0 ? "" : Turns.clock(sub.seconds()), Type.SM)
                          .color(look.muted())
                          .noWrap(),
                      k.icon(Icons.CHEVRON_RIGHT, 14).color(look.muted())))
              .radius(t.radiusMd())
              .hover(Style.empty().background(k.hover()))
              .active(Style.empty().background(k.pressed()))
              .transition(Kit.COLORS)
              .onPress(pick(new HeaderMessage.ShowAgent(s.id(), sub.id())))
              .key("agent:" + placed.path()));
      height += ENV_ROW;
    }
    float pad = t.space(2);
    float gap = t.space(0.5f);
    height += (rows.size() - 1) * gap + 2 * pad;
    return k.popover(at, ENV_WIDTH, height, card(ui.column(rows).gap(gap), pad, k), close());
  }

  /** The "…" menu: Rename, Copy Session ID, Delete. */
  private static List<MenuEntry<Message>> more(Studio studio) {
    var s = studio.agent().session();
    var out = new ArrayList<MenuEntry<Message>>();
    out.add(
        MenuEntry.<Message>item("Rename Session…", pick(new AgentMessage.Rename(s.id())))
            .icon(Icons.PENCIL));
    out.add(
        MenuEntry.<Message>item("Copy Session ID", pick(new HeaderMessage.CopyId(s.id())))
            .icon(Icons.COPY));
    out.add(MenuEntry.separator());
    out.add(
        MenuEntry.<Message>item(
                "Delete Session…",
                pick(
                    new PanelMessage.Ask(
                        new Panel.Alert(
                            "Delete this session?",
                            "Its conversation and what the agent remembers of it are deleted; the"
                                + " files it changed stay as they are.",
                            "Delete",
                            new AgentMessage.Close(s.id())))))
            .icon(Icons.TRASH)
            .destructive()
            .enabled(!s.busy()));
    return out;
  }

  /** {@code then}, sent as the menu closes. */
  private static Message pick(Message then) {
    return new MenuMessage.Pick(then);
  }

  private static Message close() {
    return new MenuMessage.Close();
  }

  /** {@code body} on a popover's card, {@code pad} inside its edge. */
  private static Node<Message> card(Node.Box<Message> body, float pad, Kit<Message> k) {
    var t = k.theme();
    return body.padding(Insets.all(pad))
        .grow(1)
        .radius(t.radiusLg())
        .border(1, t.border())
        .background(t.card())
        .shadow(k.shadowLg());
  }

  /** A section's head in a popover: its name, and on the right a quieter count. */
  private static Node.Box<Message> head(Kit<Message> k, String name, String count) {
    var look = ChatLook.of(k.theme());
    return k.ui()
        .row(
            k.text(name, Type.SM).color(look.muted()).grow(1).maxLines(1),
            k.text(count, Type.SM).color(look.muted()).noWrap())
        .align(Align.CENTER)
        .height(ENV_HEAD)
        .padding(Insets.symmetric(0, k.theme().space(2)));
  }

  /** A row of the Environment popover: {@code icon}, then {@code content}. */
  private static Node.Box<Message> line(Kit<Message> k, Icon icon, List<Node<Message>> content) {
    return line(k, k.icon(icon, 16).color(ChatLook.of(k.theme()).secondary()), content);
  }

  private static Node.Box<Message> line(
      Kit<Message> k, Node<Message> lead, List<Node<Message>> content) {
    var all = new ArrayList<Node<Message>>(content.size() + 1);
    all.add(k.slot(lead));
    all.addAll(content);
    var t = k.theme();
    return new Node.Box<>(Axis.ROW, List.copyOf(all), Style.empty(), List.of())
        .gap(t.space(2))
        .align(Align.CENTER)
        .height(ENV_ROW)
        .padding(Insets.symmetric(0, t.space(1)));
  }

  /** How many lines {@code changes} add and remove, as {@code {added, removed}}. */
  private static int[] counts(Map<String, FileChange> changes) {
    int a = 0;
    int r = 0;
    for (var c : changes.values()) {
      var n = c.counts();
      a += n[0];
      r += n[1];
    }
    return new int[] {a, r};
  }

  /** Folder {@code p} as a short path, the home folder {@code home} as {@code ~}. */
  private static String where(Path p, Path home) {
    if (p == null) {
      return "/";
    }
    return p.startsWith(home) && !p.equals(home)
        ? "~/" + home.relativize(p)
        : p.equals(home) ? "~" : p.toString();
  }
}
