package lotus.studio.ui.agent;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Colors;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.SessionRows;
import lotus.studio.domain.agent.SidebarLines;
import lotus.studio.domain.agent.SidebarLines.Line;
import lotus.studio.domain.agent.SidebarLines.MoreLine;
import lotus.studio.domain.agent.SidebarLines.Needs;
import lotus.studio.domain.agent.SidebarLines.NeedsHeader;
import lotus.studio.domain.agent.SidebarLines.NoMatch;
import lotus.studio.domain.agent.SidebarLines.Place;
import lotus.studio.domain.agent.SidebarLines.ProjectRow;
import lotus.studio.domain.agent.SidebarLines.SessionLine;
import lotus.studio.domain.agent.SidebarLines.Where;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.markdown.Memo;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsMessage;

/**
 * The Agent view's sidebar (ADR 0124), on {@link ChatLook#sidebar}: New Session, the places (Review
 * changes, Skills &amp; MCP, Bots, Settings), the sessions that wait for the user, the projects with
 * their sessions ({@link SidebarLines}) under a search, a filter and an add button, and the provider
 * at the bottom. Pure view.
 *
 * <p>Cost: its lists are {@link Node.Split}s over row values made the same instance while they are
 * equal ({@link #intern}), so a streamed word in one session draws no row again; a row is drawn
 * again only when what it shows changes (ADR 0078). The whole is kept while nothing it shows
 * changed ({@link #view} keeps the last by identity).
 */
public final class AgentSidebarView {

  private AgentSidebarView() {}

  /** The height and corners of the New Session button. */
  static final float NEW_SESSION_HEIGHT = 36, NEW_SESSION_RADIUS = 10;

  /** A row's height, before the workbench's text scale, and its corners. */
  static final float ROW_HEIGHT = 32, ROW_RADIUS = 12;

  /** The size of a session's age. */
  static final float AGE_SIZE = 11;

  /** How far a started session's row is indented under the one that started it, per level. */
  static final float INDENT = 16;

  /** How many rows were drawn so far: a test reads how many a frame drew. */
  static volatile int drawn;

  /** What the sidebar was last drawn from, and what it drew. */
  private record Drawn(Studio studio, Theme theme, Node.Box<Message> node) {

    boolean draws(Studio s, Theme t) {
      var a = s.agent();
      var b = studio.agent();
      return theme.equals(t)
          && a.sessions() == b.sessions()
          && a.current() == b.current()
          && a.library() == b.library()
          && a.flipped() == b.flipped()
          && a.sidebar() == b.sidebar()
          && a.ready() == b.ready()
          && s.pickers() == studio.pickers()
          && s.menu() == studio.menu()
          && s.review() == studio.review()
          && s.settingsPage() == studio.settingsPage()
          && s.settings() == studio.settings()
          && s.folder().root().equals(studio.folder().root())
          && s.git().repo() == studio.git().repo();
    }
  }

  private static volatile Drawn last;

  /** The sidebar for {@code s}. */
  public static Node.Box<Message> view(Studio s, Kit<Message> k) {
    var drawn = last;
    if (drawn != null && drawn.draws(s, k.theme())) {
      return drawn.node();
    }
    var node = draw(s, k);
    last = new Drawn(s, k.theme(), node);
    return node;
  }

  private static Node.Box<Message> draw(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var start =
        k.item(
                Kit.Size.LG,
                false,
                List.of(
                    ui.spacer(),
                    k.icon(Icons.CIRCLE_PLUS, 16).color(look.ink()),
                    k.text("New Session", Type.SM)
                        .fontWeight(FontWeight.MEDIUM)
                        .color(look.ink())
                        .noWrap(),
                    ui.spacer()))
            .height(NEW_SESSION_HEIGHT * t.textScale())
            .radius(NEW_SESSION_RADIUS)
            .border(1, t.border())
            .background(look.page())
            .onPress((Message) new AgentMessage.NewSession())
            .access(Access.of(Role.BUTTON).label("New Session"));
    var context = new Context(new Hashed(t), s.agent().session().id());
    var top =
        ui.column(split(k, interned(SidebarLines.places(s)), context))
            .gap(t.space(0.25f))
            .padding(Insets.of(t.space(2), t.space(2), 0, t.space(2)));
    var waiting = interned(SidebarLines.needs(s));
    var children = new ArrayList<Node<Message>>();
    children.add(ui.column(start).padding(Insets.of(t.space(3), t.space(3), 0, t.space(3))));
    children.add(top);
    if (!waiting.isEmpty()) {
      children.add(
          ui.column(split(k, waiting, context))
              .gap(t.space(0.25f))
              .padding(Insets.of(t.space(2), t.space(2), 0, t.space(2)))
              .key("needs-you"));
    }
    children.add(header(s, k));
    var side = s.pickers().sidebar();
    if (side.searching()) {
      children.add(
          ui.row(
                  k.input(
                          side.query(),
                          "Search sessions",
                          q -> (Message) new SidebarMessage.Query(q),
                          true,
                          Kit.Size.SM,
                          "Search sessions")
                      .onKey("escape", new SidebarMessage.Search(false))
                      .grow(1))
              .padding(Insets.of(0, t.space(3), t.space(2), t.space(3)))
              .key("search"));
    }
    children.add(
        ui.column(
                ui.column(split(k, interned(SidebarLines.projects(s)), context))
                    .gap(t.space(0.25f))
                    .padding(Insets.symmetric(0, t.space(2))))
            .grow(1)
            .scrollY()
            .key("projects"));
    children.add(provider(s, k).key("provider"));
    return new Node.Box<Message>(Axis.COLUMN, children, Style.empty(), List.of())
        .width(s.agent().sidebar())
        .background(look.sidebar());
  }

  /** A value whose hash is worked out once: the theme is compared on every row of every frame. */
  private record Hashed(Object of, int hash) {
    Hashed(Object of) {
      this(of, of.hashCode());
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Hashed h && h.hash == hash && (h.of == of || h.of.equals(of));
    }

    @Override
    public int hashCode() {
      return hash;
    }
  }

  /** What every row is drawn from besides its value: the theme and the session shown. */
  private record Context(Hashed theme, String current) {}

  private static final Memo<Line, Line> LINES = new Memo<>(1024, 1024, x -> 1);

  /** The first instance of a row equal to {@code line}, so the split keeps its node. */
  static <L extends Line> L intern(L line) {
    @SuppressWarnings("unchecked") // the memo answers each line with itself or one equal to it
    var same = (L) LINES.get(line, x -> x);
    return same;
  }

  private static <L extends Line> List<L> interned(List<L> lines) {
    var out = new ArrayList<L>(lines.size());
    for (var line : lines) {
      out.add(intern(line));
    }
    return out;
  }

  private static Node.Split<Message> split(
      Kit<Message> k, List<? extends Line> lines, Context context) {
    return k.ui()
        .split(lines, Line::key, context, x -> false, (line, c) -> draw(line, c.current(), k));
  }

  private static Node<Message> draw(Line line, String current, Kit<Message> k) {
    drawn++;
    var t = k.theme();
    return switch (line) {
      case Place p -> place(p, current, k);
      case NeedsHeader n -> heading(k, "Needs you");
      case Needs n -> needsRow(n, k);
      case ProjectRow p -> projectRow(p, k);
      case SessionLine r -> row(r, k);
      case MoreLine more -> more(more, k);
      case NoMatch n ->
          k.ui()
              .row(k.text(n.said(), Type.XS).color(t.mutedForeground()))
              .padding(Insets.symmetric(t.space(2), t.space(3)));
    };
  }

  /** The icon of a place. */
  private static Icon icon(Where w) {
    return switch (w) {
      case REVIEW -> Icons.GIT_PULL_REQUEST;
      case SETUP -> Icons.PACKAGE;
      case BOTS -> Icons.BOT;
      case SETTINGS -> Icons.SETTINGS;
    };
  }

  private static Node<Message> place(Place p, String current, Kit<Message> k) {
    var look = ChatLook.of(k.theme());
    var row =
        shaped(
            k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    k.slot(k.icon(icon(p.where()), 15).color(look.ink())),
                    k.text(p.where().label(), Type.SM)
                        .color(look.ink())
                        .fontWeight(p.selected() ? FontWeight.MEDIUM : FontWeight.REGULAR)
                        .maxLines(1)
                        .grow(1))),
            k);
    row =
        switch (p.where()) {
          case REVIEW -> row.onPress(new ReviewMessage.Open(current));
          case SETUP -> row.onPress(new SettingsMessage.ShowAt(Setting.Section.SETUP));
          case BOTS ->
              row.onPressAt(at -> new MenuMessage.Show(new ContextMenu.SidebarBots(), at));
          case SETTINGS -> row.onPress(new SettingsMessage.ShowAt(Setting.Section.GENERAL));
        };
    return selected(row.access(Access.of(Role.BUTTON).label(p.where().label())), p.selected(), k);
  }

  /** {@code row} on the selected colour when {@code on}. */
  private static Node.Box<Message> selected(Node.Box<Message> row, boolean on, Kit<Message> k) {
    if (!on) {
      return row;
    }
    var look = ChatLook.of(k.theme());
    return row.background(look.selected())
        .hover(Style.empty().background(Colors.over(k.hover(), look.selected())))
        .active(Style.empty().background(Colors.over(k.pressed(), look.selected())));
  }

  private static Node<Message> needsRow(Needs n, Kit<Message> k) {
    var t = k.theme();
    var look = ChatLook.of(t);
    var parts = new ArrayList<Node<Message>>();
    parts.add(k.slot(k.tabDot(t.warning())));
    parts.add(k.text(n.title(), Type.SM).color(look.ink()).maxLines(1).grow(1).giveUp(1));
    parts.add(k.text(n.project(), Type.XS).color(look.muted()).maxLines(1).noWrap());
    if (!n.age().isEmpty()) {
      parts.add(age(n.age(), k));
    }
    return shaped(k.item(Kit.Size.DEFAULT, false, parts), k)
        .onPress(new AgentMessage.Select(n.id()))
        .tooltip(n.title() + " waits for you")
        .access(Access.of(Role.BUTTON).label(n.title() + " waits for you"));
  }

  private static Node<Message> heading(Kit<Message> k, String name) {
    var t = k.theme();
    var look = ChatLook.of(t);
    var parts = new ArrayList<Node<Message>>();
    parts.add(k.text(name, Type.SM).color(look.muted()));
    return new Node.Box<Message>(Axis.ROW, parts, Style.empty(), List.of())
        .gap(t.space(1))
        .align(Align.CENTER)
        .height(t.space(8))
        .padding(Insets.of(0, 0, 0, t.space(1)));
  }

  /** The Projects heading: its search, filter and add buttons. */
  private static Node<Message> header(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var side = s.pickers().sidebar();
    var label = k.text("Projects", Type.SM).color(look.muted());
    Node<Message> chip =
        side.filter() == SessionRows.Filter.ALL
            ? ui.row()
            : k.text("· " + side.filter().label(), Type.XS).color(look.muted()).noWrap();
    return ui.row(
            label,
            chip,
            ui.spacer(),
            k.iconButton(
                Icons.SEARCH,
                new SidebarMessage.Search(!side.searching()),
                Kit.Size.XS,
                side.searching() ? "Close Search" : "Search Sessions"),
            k.iconMenuButton(
                    Icons.SLIDERS_HORIZONTAL,
                    at -> new MenuMessage.Show(new ContextMenu.SidebarFilter(), at),
                    Kit.Size.XS)
                .tooltip("Filter Sessions"),
            k.iconButton(Icons.PLUS, new FilesMessage.Choose(), Kit.Size.XS, "Add Project"))
        .gap(t.space(0.5f))
        .align(Align.CENTER)
        .height(t.space(9))
        .padding(Insets.of(t.space(2), t.space(2), 0, t.space(3)))
        .key("projects-header");
  }

  private static Node<Message> projectRow(ProjectRow p, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var label =
        k.text(p.name(), Type.SM)
            .color(p.selected() ? t.foreground() : t.mutedForeground())
            .maxLines(1);
    Node<Message> chip =
        p.branch().isEmpty()
            ? ui.row()
            : ui.row(
                    k.icon(Icons.GIT_BRANCH, 12).color(t.mutedForeground()),
                    k.text(p.branch(), Type.XS)
                        .color(t.mutedForeground())
                        .fontFamily(t.fonts().mono())
                        .maxLines(1)
                        .maxWidth(t.space(30)))
                .gap(t.space(1))
                .align(Align.CENTER);
    var row =
        shaped(
            k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    k.slot(k.icon(Icons.FOLDER, 14).color(t.mutedForeground())),
                    (p.selected() ? label.fontWeight(FontWeight.MEDIUM) : label).grow(1),
                    chip)),
            k);
    return p.open() ? row : row.onPress(new FilesMessage.Open(p.root()));
  }

  /** A session's age, small and muted. */
  private static Node.Text<Message> age(String age, Kit<Message> k) {
    var t = k.theme();
    return k.text(age, Type.XS)
        .fontSize(AGE_SIZE * t.textScale())
        .color(ChatLook.of(t).muted())
        .noWrap();
  }

  /** The mark of a session that {@code status} says how it stands. */
  private static Node<Message> mark(SessionRows.Status status, Kit<Message> k) {
    var t = k.theme();
    return switch (status) {
      case RUNNING -> k.slot(k.tabSpinner());
      case WAITING -> k.slot(k.tabDot(t.warning()));
      case UNSEEN -> k.slot(k.tabDot(ChatLook.of(t).accent()));
      case IDLE -> k.slot(k.ui().row());
    };
  }

  /**
   * A session's row: its fold chevron when it started others, its mark, its title, how many of
   * those it started run, its age, and its pin; under the pointer, its pin and menu buttons.
   */
  private static Node<Message> row(SessionLine r, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var parts = new ArrayList<Node<Message>>();
    if (r.depth() > 0) {
      parts.add(ui.row().width(INDENT * r.depth() * t.textScale()));
    }
    if (r.children() > 0) {
      parts.add(
          k.iconButton(
              r.folded() ? Icons.CHEVRON_RIGHT : Icons.CHEVRON_DOWN,
              new SidebarMessage.Fold(r.id()),
              Kit.Size.XS,
              r.folded() ? "Show the sessions it started" : "Hide the sessions it started"));
    }
    if (r.children() == 0 || r.status() != SessionRows.Status.IDLE) {
      parts.add(mark(r.status(), k));
    }
    parts.add(k.text(r.title(), Type.SM).color(look.ink()).maxLines(1).grow(1).giveUp(1));
    if (r.running() > 0) {
      parts.add(k.text(r.running() + " running", Type.XS).color(look.muted()).noWrap());
    }
    if (!r.age().isEmpty()) {
      parts.add(age(r.age(), k));
    }
    var menu = new ContextMenu.SidebarRow(r.project(), r.id(), r.live());
    if (r.hot()) {
      parts.add(
          k.iconButton(
              Icons.PIN,
              new SidebarMessage.Pin(r.id(), !r.pinned()),
              Kit.Size.XS,
              r.pinned() ? "Unpin" : "Pin"));
      parts.add(
          k.iconMenuButton(Icons.ELLIPSIS, at -> new MenuMessage.Show(menu, at), Kit.Size.XS)
              .tooltip("More"));
    } else if (r.pinned()) {
      parts.add(k.icon(Icons.PIN, 12).color(look.muted()));
    }
    var key = r.key();
    Message open = r.live() ? new AgentMessage.Select(r.id()) : new AgentMessage.Reopen(r.id());
    var row =
        shaped(k.item(Kit.Size.DEFAULT, false, parts), k)
            .onPress(open)
            .onHoverChange(over -> new SidebarMessage.Hover(key, over))
            .onContextMenu(a -> new MenuMessage.Show(menu, a))
            .access(Access.of(Role.BUTTON).label(r.label()));
    return selected(row, r.selected(), k);
  }

  /** The row that shows more of a project's sessions, or fewer. */
  private static Node<Message> more(MoreLine l, Kit<Message> k) {
    var label = l.more() ? "Show less" : "Show more";
    return shaped(
            k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    k.slot(k.ui().row()),
                    k.text(label, Type.SM).color(ChatLook.of(k.theme()).muted()).maxLines(1))),
            k)
        .onPress(new AgentMessage.Flip(Agent.sessions(l.project())));
  }

  /**
   * The provider the sessions run on: its name, and its host under it; pressing it opens the AI
   * settings.
   */
  private static Node<Message> provider(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var p = SidebarLines.provider(s);
    var lines = new ArrayList<Node<Message>>();
    lines.add(
        k.text(p.name(), Type.SM).fontWeight(FontWeight.MEDIUM).color(look.ink()).maxLines(1));
    if (!p.said().isEmpty()) {
      lines.add(k.text(p.said(), Type.XS).color(look.muted()).maxLines(1));
    }
    var row =
        k.item(
                Kit.Size.LG,
                false,
                List.of(
                    k.slot(k.icon(Icons.SPARKLES, 15).color(look.ink())),
                    new Node.Box<Message>(Axis.COLUMN, lines, Style.empty(), List.of()).grow(1),
                    k.icon(Icons.SETTINGS, 13).color(look.muted())))
            .height(t.space(11) * t.textScale())
            .onPress(new SettingsMessage.ShowAt(Setting.Section.MODEL))
            .tooltip("Open " + p.name() + "'s settings")
            .access(
                Access.of(Role.BUTTON)
                    .label(p.said().isEmpty() ? p.name() : p.name() + ", " + p.said()));
    return ui.column(row).padding(Insets.symmetric(t.space(2), t.space(2)));
  }

  /** {@code row} as tall and as round as a row of the sidebar. */
  private static Node.Box<Message> shaped(Node.Box<Message> row, Kit<Message> k) {
    return row.height(ROW_HEIGHT * k.theme().textScale()).radius(ROW_RADIUS);
  }
}
