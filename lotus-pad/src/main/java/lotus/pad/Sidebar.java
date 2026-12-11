package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.agent.Session;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Cmd;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Colors;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.pad.agent.SessionList;
import lotus.pad.agent.SessionRows;
import lotus.pad.text.Memo;

/**
 * The Agent view's sidebar (ADR 0124): New Session, the places (Review changes, Skills &amp; MCP,
 * Bots, Settings), the sessions that wait for the user, the projects with their sessions ({@link
 * ProjectSessions}) under a search, a filter and an add button, and the shown session's provider at
 * the bottom.
 *
 * <p>Its lists are {@link Node.Split}s over row values ({@link Line}) made the same instance while
 * they are equal ({@link #intern}), so a streamed word in one session draws no row again; a row is
 * drawn again only when what it shows changes (ADR 0078).
 */
final class Sidebar {

  private Sidebar() {}

  /**
   * What the sidebar remembers besides the model it shows.
   *
   * @param searching the search field is open
   * @param query what the search field holds
   * @param filter the filter menu's choice
   * @param pins the sessions pinned first in their project: a session's file, or its id in this run
   *     while it has none; kept in the folder's {@link Workspace}
   * @param unseen the sessions of this run whose reply came while another was shown, by id
   * @param folded the sessions whose children are folded away, by row key
   * @param hot the row under the pointer, which shows its pin and menu buttons
   */
  record State(
      boolean searching,
      String query,
      SessionRows.Filter filter,
      Set<String> pins,
      Set<String> unseen,
      Set<String> folded,
      Optional<String> hot) {
    State {
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(filter, "filter");
      pins = Set.copyOf(pins);
      unseen = Set.copyOf(unseen);
      folded = Set.copyOf(folded);
      Objects.requireNonNull(hot, "hot");
    }

    static final State EMPTY =
        new State(
            false, "", SessionRows.Filter.ALL, Set.of(), Set.of(), Set.of(), Optional.empty());

    State searching(boolean on, String q) {
      return new State(on, q, filter, pins, unseen, folded, hot);
    }

    State filter(SessionRows.Filter f) {
      return new State(searching, query, f, pins, unseen, folded, hot);
    }

    State pins(Set<String> p) {
      return new State(searching, query, filter, p, unseen, folded, hot);
    }

    State unseen(Set<String> u) {
      return new State(searching, query, filter, pins, u, folded, hot);
    }

    State folded(Set<String> f) {
      return new State(searching, query, filter, pins, unseen, f, hot);
    }

    State hot(Optional<String> h) {
      return h.equals(hot) ? this : new State(searching, query, filter, pins, unseen, folded, h);
    }

    /** Whether the session {@code key}, kept in {@code file} ({@code ""} if none), is pinned. */
    boolean pinned(String key, String file) {
      return pins.contains(key) || !file.isEmpty() && pins.contains(file);
    }

    /** Whether a search or a filter narrows the lists. */
    boolean narrowed() {
      return filter != SessionRows.Filter.ALL || !query.isBlank();
    }
  }

  // ---- messages ---------------------------------------------------------------------------------

  /** Messages of the sidebar. */
  sealed interface Msg extends Pad.Msg
      permits Search, Query, SetFilter, Pin, Fold, Hover, CopyId, DeleteKept {}

  /** Open the search field, or close it and forget what it held. */
  record Search(boolean open) implements Msg {}

  /** The search field holds {@code text}. */
  record Query(String text) implements Msg {}

  /** List only the sessions {@code filter} keeps. */
  record SetFilter(SessionRows.Filter filter) implements Msg {}

  /** Pin session {@code key} (kept in {@code file}, {@code ""} if none) first, or unpin it. */
  record Pin(String key, String file, boolean on) implements Msg {}

  /** Fold or unfold the sessions session {@code key} started. */
  record Fold(String key) implements Msg {}

  /** The pointer came onto row {@code key}, or left it. */
  record Hover(String key, boolean over) implements Msg {}

  /** Copy session {@code key}'s id: its backend's id for the conversation, else its file. */
  record CopyId(String key) implements Msg {}

  /** Delete the session kept in {@code file}, not open in this run. */
  record DeleteKept(String file) implements Msg {}

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var side = m.projects().sidebar();
    var h = m.harness();
    return switch (msg) {
      case Search(var open) -> Next.of(with(m, side.searching(open, open ? side.query() : "")));
      case Query(var text) -> Next.of(with(m, side.searching(true, text)));
      case SetFilter(var filter) -> Next.of(with(m, side.filter(filter)));
      case Pin(var key, var file, var on) -> {
        var pins = new HashSet<>(side.pins());
        if (on) {
          pins.add(file.isEmpty() ? key : file);
        } else {
          pins.remove(key);
          pins.remove(file);
        }
        yield Next.of(with(m, side.pins(pins)));
      }
      case Fold(var key) -> {
        var folded = new HashSet<>(side.folded());
        if (!folded.remove(key)) {
          folded.add(key);
        }
        yield Next.of(with(m, side.folded(folded)));
      }
      case Hover(var key, var over) ->
          Next.of(
              with(
                  m,
                  over
                      ? side.hot(Optional.of(key))
                      : side.hot().filter(key::equals).isPresent()
                          ? side.hot(Optional.empty())
                          : side));
      case CopyId(var key) -> {
        var text =
            h.byId(key)
                .map(s ->
                    s.backend().id().isEmpty()
                        ? Harness.file(h, key, env.sessions())
                        : s.backend().id())
                .orElse(key);
        yield Menus.update(m, new Menus.Copy(text), env);
      }
      case DeleteKept(var file) -> {
        var pins = new HashSet<>(side.pins());
        pins.remove(file);
        var gone = m.harness(h.library(h.library().forgotten(file)));
        yield Next.of(
            with(gone, side.pins(pins)),
            Cmd.perform(
                () -> {
                  env.agent().discard(file);
                  env.sessions().delete(file);
                  return 0L;
                },
                r -> new Harness.Kept("", r)));
      }
    };
  }

  private static Pad.Model with(Pad.Model m, State s) {
    var p = m.projects();
    return s == p.sidebar() ? m : m.projects(p.sidebar(s));
  }

  /**
   * {@code next} remembering which sessions got a reply while not shown ({@link State#unseen}): one
   * that ran in {@code before} and is idle now, unless it is the one shown; the shown one is seen.
   * The same {@code next} when the harness did not change.
   */
  static Next<Pad.Model, Pad.Msg> observed(Pad.Model before, Next<Pad.Model, Pad.Msg> next) {
    var after = next.state();
    var hb = before.harness();
    var ha = after.harness();
    if (ha == hb) {
      return next;
    }
    var side = after.projects().sidebar();
    var unseen = side.unseen();
    var shown = ha.session().id();
    Set<String> out = null;
    var was = hb.sessions();
    var now = ha.sessions();
    if (was != now) {
      for (int i = 0; i < now.size(); i++) {
        var s = now.get(i);
        if (s.phase() != Session.Phase.IDLE || s.id().equals(shown) || unseen.contains(s.id())) {
          continue;
        }
        var then =
            i < was.size() && was.get(i).id().equals(s.id())
                ? was.get(i)
                : hb.byId(s.id()).orElse(null);
        if (then != null && then.phase() == Session.Phase.RUNNING) {
          if (out == null) {
            out = new HashSet<>(unseen);
          }
          out.add(s.id());
        }
      }
    }
    if (unseen.contains(shown) || !unseen.isEmpty() && was.size() != now.size()) {
      if (out == null) {
        out = new HashSet<>(unseen);
      }
      out.remove(shown);
      out.removeIf(id -> ha.byId(id).isEmpty());
    }
    if (out == null || out.equals(unseen)) {
      return next;
    }
    return Next.of(with(after, side.unseen(out)), next.cmd());
  }

  /** How session {@code s} of this run stands, given the ones with an unseen reply. */
  static SessionRows.Status status(Session s, Set<String> unseen) {
    return switch (s.phase()) {
      case RUNNING -> SessionRows.Status.RUNNING;
      case ASKING -> SessionRows.Status.WAITING;
      case IDLE -> unseen.contains(s.id()) ? SessionRows.Status.UNSEEN : SessionRows.Status.IDLE;
    };
  }

  // ---- rows -------------------------------------------------------------------------------------

  /** A row of the sidebar's lists, as a value: equal values draw equal rows. */
  sealed interface Line
      permits Place,
          NeedsHeader,
          Needs,
          ProjectRow,
          WorktreeRow,
          ProjectSessions.SessionLine,
          ProjectSessions.MoreLine,
          NoMatch {
    /** Its identity among the rows. */
    String key();
  }

  /** The kinds of place. */
  enum Where {
    REVIEW("Review changes", Icons.GIT_PULL_REQUEST),
    SETUP("Skills & MCP", Icons.PACKAGE),
    BOTS("Bots", Icons.BOT),
    SETTINGS("Settings", Icons.SETTINGS);

    final String label;
    final Icon icon;

    Where(String label, Icon icon) {
      this.label = label;
      this.icon = icon;
    }
  }

  /** A place, selected while it is shown. */
  record Place(Where where, boolean selected) implements Line {
    @Override
    public String key() {
      return "place:" + where.name().toLowerCase(Locale.ROOT);
    }
  }

  /** The heading of the sessions that wait for the user. */
  record NeedsHeader(int count) implements Line {
    @Override
    public String key() {
      return "needs";
    }
  }

  /** A session that waits for the user: pressing it shows it, at the card that waits. */
  record Needs(String id, String title, String project, String age, int live) implements Line {
    @Override
    public String key() {
      return "needs:" + id;
    }
  }

  /** A project, with its branch; {@code several} when it has worktrees, {@code open} shows them. */
  record ProjectRow(
      Path root, String name, String branch, boolean selected, boolean several, boolean open)
      implements Line {
    @Override
    public String key() {
      return root.toString();
    }
  }

  /** One of a project's other worktrees. */
  record WorktreeRow(Path path, String name, String branch, boolean selected) implements Line {
    @Override
    public String key() {
      return "worktree:" + path;
    }
  }

  /** Nothing the search or the filter keeps. */
  record NoMatch(String said) implements Line {
    @Override
    public String key() {
      return "no-match";
    }
  }

  private static final Memo<Line, Line> LINES = new Memo<>(1024, 1024, x -> 1);

  /** The first instance of a row equal to {@code line}, so the split keeps its node. */
  static <L extends Line> L intern(L line) {
    @SuppressWarnings("unchecked") // the memo answers each line with itself or one equal to it
    var same = (L) LINES.get(line, x -> x);
    return same;
  }

  /** How many rows were drawn so far: a test reads how many a frame drew. */
  static volatile int drawn;

  // ---- the view ---------------------------------------------------------------------------------

  /** The height and corners of the New Session button. */
  static final float NEW_SESSION_HEIGHT = 36, NEW_SESSION_RADIUS = 10;

  /** The sidebar, on {@link ChatLook#sidebar}, as wide as the user made it. */
  static Node<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k) {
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
            .onPress(new Harness.NewSession())
            .access(Access.of(Role.BUTTON).label("New Session"));
    var context = new HarnessView.Hashed(t);
    var top =
        ui.column(split(k, places(m), context))
            .gap(t.space(0.25f))
            .padding(Insets.of(t.space(2), t.space(2), 0, t.space(2)));
    var waiting = needs(m);
    var children = new ArrayList<Node<Pad.Msg>>();
    children.add(ui.column(start).padding(Insets.of(t.space(3), t.space(3), 0, t.space(3))));
    children.add(top);
    if (!waiting.isEmpty()) {
      children.add(
          ui.column(split(k, waiting, context))
              .gap(t.space(0.25f))
              .padding(Insets.of(t.space(2), t.space(2), 0, t.space(2)))
              .key("needs-you"));
    }
    children.add(header(m, k));
    var side = m.projects().sidebar();
    if (side.searching()) {
      children.add(
          ui.row(
                  k.input(
                          side.query(),
                          "Search sessions",
                          Query::new,
                          true,
                          Kit.Size.SM,
                          "Search sessions")
                      .onKey("escape", new Search(false))
                      .grow(1))
              .padding(Insets.of(0, t.space(3), t.space(2), t.space(3)))
              .key("search"));
    }
    children.add(
        ui.column(
                ui.column(split(k, projects(m), context))
                    .gap(t.space(0.25f))
                    .padding(Insets.symmetric(0, t.space(2))))
            .grow(1)
            .scrollY()
            .key("projects"));
    children.add(provider(m, k).key("provider"));
    return new Node.Box<Pad.Msg>(Axis.COLUMN, children, Style.empty(), List.of())
        .width(m.prefs().sidebar(m.harness().view()))
        .background(look.sidebar());
  }

  private static Node.Split<Pad.Msg> split(
      Kit<Pad.Msg> k, List<? extends Line> lines, HarnessView.Hashed context) {
    return k.ui().split(lines, Line::key, context, x -> false, (line, c) -> draw(line, k));
  }

  private static Node<Pad.Msg> draw(Line line, Kit<Pad.Msg> k) {
    drawn++;
    return switch (line) {
      case Place p -> place(p, k);
      case NeedsHeader n -> heading(k, "Needs you", Optional.empty());
      case Needs n -> needsRow(n, k);
      case ProjectRow p -> projectRow(p, k);
      case WorktreeRow w ->
          k.ui()
              .row(
                  k.ui().row().width(k.theme().space(4)),
                  shell(
                          k,
                          k.slot(k.icon(Icons.GIT_BRANCH, 13).color(k.theme().mutedForeground())),
                          w.name(),
                          w.branch(),
                          w.selected(),
                          w.path(),
                          false)
                      .grow(1));
      case ProjectSessions.SessionLine s -> ProjectSessions.row(s, k);
      case ProjectSessions.MoreLine more -> ProjectSessions.more(more, k);
      case NoMatch n ->
          k.ui()
              .row(k.text(n.said(), Type.XS).color(k.theme().mutedForeground()))
              .padding(Insets.symmetric(k.theme().space(2), k.theme().space(3)));
    };
  }

  /** The places, the one shown selected. */
  static List<Place> places(Pad.Model m) {
    var dialog = m.harness().dialog().orElse(null);
    var menu = m.menu().map(Menus.Menu::target).orElse(null);
    var out = new ArrayList<Place>(Where.values().length);
    for (var w : Where.values()) {
      boolean on =
          switch (w) {
            case REVIEW -> dialog instanceof Review.Open;
            case SETUP ->
                dialog instanceof Settings.Open o && o.section() == Settings.Section.SETUP;
            case BOTS -> dialog instanceof Crews.Editing || menu instanceof Menus.SidebarBots;
            case SETTINGS ->
                dialog instanceof Settings.Open o && o.section() != Settings.Section.SETUP;
          };
      out.add(intern(new Place(w, on)));
    }
    return out;
  }

  private static Node<Pad.Msg> place(Place p, Kit<Pad.Msg> k) {
    var t = k.theme();
    var look = ChatLook.of(t);
    var row =
        ProjectSessions.shaped(
            k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    k.slot(k.icon(p.where().icon, 15).color(look.ink())),
                    k.text(p.where().label, Type.SM)
                        .color(look.ink())
                        .fontWeight(p.selected() ? FontWeight.MEDIUM : FontWeight.REGULAR)
                        .maxLines(1)
                        .grow(1))),
            k);
    row =
        switch (p.where()) {
          case REVIEW -> row.onPress(new GitPanel.ReviewAt("", false));
          case SETUP -> row.onPress(new Settings.Show(Settings.Section.SETUP));
          case BOTS -> row.onPressAt(at -> new Menus.ShowMenu(new Menus.SidebarBots(), at));
          case SETTINGS -> row.onPress(new Settings.Show(Settings.Section.GENERAL));
        };
    return selected(row.access(Access.of(Role.BUTTON).label(p.where().label)), p.selected(), k);
  }

  /** {@code row} on the selected colour when {@code on}. */
  static Node.Box<Pad.Msg> selected(Node.Box<Pad.Msg> row, boolean on, Kit<Pad.Msg> k) {
    if (!on) {
      return row;
    }
    var look = ChatLook.of(k.theme());
    return row.background(look.selected())
        .hover(Style.empty().background(Colors.over(k.hover(), look.selected())))
        .active(Style.empty().background(Colors.over(k.pressed(), look.selected())));
  }

  /** The sessions of every project that wait for the user, newest first, under their heading. */
  static List<Line> needs(Pad.Model m) {
    var h = m.harness();
    var items = new ArrayList<SessionRows.Item>();
    var sessions = h.sessions();
    for (var s : sessions) {
      if (s.phase() == Session.Phase.ASKING) {
        var at = h.library().keptAt().get(s.id());
        items.add(
            new SessionRows.Item(
                s.id(),
                s.title(),
                at == null ? Long.MAX_VALUE : at,
                SessionRows.Status.WAITING,
                false,
                Optional.empty()));
      }
    }
    if (items.isEmpty()) {
      return List.of();
    }
    long now = h.library().listedAt();
    var out = new ArrayList<Line>(items.size() + 1);
    out.add(intern(new NeedsHeader(items.size())));
    for (var i : SessionRows.needsYou(items)) {
      var s = h.byId(i.key()).orElseThrow();
      var root = h.layout().root(s.id(), m.root());
      var project = m.projects().owner(root).orElse(root);
      var name =
          project.getFileName() == null ? project.toString() : project.getFileName().toString();
      out.add(
          intern(
              new Needs(
                  s.id(),
                  s.title(),
                  name,
                  i.at() == Long.MAX_VALUE ? "" : SessionList.age(now, i.at()),
                  sessions.indexOf(s))));
    }
    return out;
  }

  private static Node<Pad.Msg> needsRow(Needs n, Kit<Pad.Msg> k) {
    var t = k.theme();
    var look = ChatLook.of(t);
    var parts = new ArrayList<Node<Pad.Msg>>();
    parts.add(k.slot(k.tabDot(t.warning())));
    parts.add(k.text(n.title(), Type.SM).color(look.ink()).maxLines(1).grow(1).giveUp(1));
    parts.add(k.text(n.project(), Type.XS).color(look.muted()).maxLines(1).noWrap());
    if (!n.age().isEmpty()) {
      parts.add(ProjectSessions.age(n.age(), k));
    }
    return ProjectSessions.shaped(k.item(Kit.Size.DEFAULT, false, parts), k)
        .onPress(new Harness.PickSession(n.live()))
        .tooltip(n.title() + " waits for you")
        .access(Access.of(Role.BUTTON).label(n.title() + " waits for you"));
  }

  private static Node<Pad.Msg> heading(Kit<Pad.Msg> k, String name, Optional<String> said) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var parts = new ArrayList<Node<Pad.Msg>>();
    parts.add(k.text(name, Type.SM).color(look.muted()));
    said.ifPresent(s -> parts.add(k.text("· " + s, Type.XS).color(look.muted()).noWrap()));
    return new Node.Box<Pad.Msg>(Axis.ROW, parts, Style.empty(), List.of())
        .gap(t.space(1))
        .align(Align.CENTER)
        .height(t.space(8))
        .padding(Insets.of(0, 0, 0, t.space(1)));
  }

  /** The Projects heading: its search, filter and add buttons. */
  private static Node<Pad.Msg> header(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var side = m.projects().sidebar();
    var label = k.text("Projects", Type.SM).color(look.muted());
    Node<Pad.Msg> chip =
        side.filter() == SessionRows.Filter.ALL
            ? ui.row()
            : k.text("· " + side.filter().label(), Type.XS).color(look.muted()).noWrap();
    return ui.row(
            label,
            chip,
            ui.spacer(),
            k.iconButton(
                Icons.SEARCH,
                new Search(!side.searching()),
                Kit.Size.XS,
                side.searching() ? "Close Search" : "Search Sessions"),
            k.iconMenuButton(
                    Icons.SLIDERS_HORIZONTAL,
                    at -> new Menus.ShowMenu(new Menus.SidebarFilter(), at),
                    Kit.Size.XS)
                .tooltip("Filter Sessions"),
            k.iconButton(Icons.PLUS, new Projects.Add(), Kit.Size.XS, "Add Project"))
        .gap(t.space(0.5f))
        .align(Align.CENTER)
        .height(t.space(9))
        .padding(Insets.of(t.space(2), t.space(2), 0, t.space(3)))
        .key("projects-header");
  }

  /**
   * The projects as rows: each folder with its branch, its other worktrees when opened, then its
   * sessions ({@link ProjectSessions#lines}). While a search or a filter narrows them, a project
   * none of whose sessions it keeps is left out.
   */
  static List<Line> projects(Pad.Model m) {
    var p = m.projects();
    var side = p.sidebar();
    var activeProject = p.owner(m.root()).orElse(m.root());
    var rows = new ArrayList<Line>();
    for (var root : p.roots()) {
      var sessions = ProjectSessions.lines(m, root);
      if (side.narrowed() && sessions.isEmpty()) {
        continue;
      }
      var git = Optional.ofNullable(p.git().get(root));
      boolean several = git.map(g -> g.worktrees().size() > 1).orElse(false);
      boolean open = p.expanded().contains(root);
      var name = root.getFileName() == null ? root.toString() : root.getFileName().toString();
      var branch = git.map(g -> g.at(root).label()).orElse("");
      boolean selected = m.root().equals(root) || !open && activeProject.equals(root);
      rows.add(intern(new ProjectRow(root, name, branch, selected, several, open)));
      if (several && open) {
        for (var w : git.get().worktrees()) {
          if (w.path().equals(root)) {
            continue;
          }
          var wname =
              w.path().getFileName() == null
                  ? w.path().toString()
                  : w.path().getFileName().toString();
          rows.add(intern(new WorktreeRow(w.path(), wname, w.label(), m.root().equals(w.path()))));
        }
      }
      rows.addAll(sessions);
    }
    if (side.narrowed() && rows.isEmpty()) {
      rows.add(intern(new NoMatch("No sessions match.")));
    }
    return rows;
  }

  private static Node<Pad.Msg> projectRow(ProjectRow p, Kit<Pad.Msg> k) {
    var t = k.theme();
    Node<Pad.Msg> lead =
        p.several()
            ? k.iconButton(
                p.open() ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT,
                new Projects.Toggle(p.root()),
                Kit.Size.XS)
            : k.slot(k.icon(Icons.FOLDER, 14).color(t.mutedForeground()));
    return shell(k, lead, p.name(), p.branch(), p.selected(), p.root(), true);
  }

  private static Node.Box<Pad.Msg> shell(
      Kit<Pad.Msg> k,
      Node<Pad.Msg> lead,
      String name,
      String branch,
      boolean selected,
      Path folder,
      boolean root) {
    var ui = k.ui();
    var t = k.theme();
    var label =
        k.text(name, Type.SM).color(selected ? t.foreground() : t.mutedForeground()).maxLines(1);
    Node<Pad.Msg> chip =
        branch.isEmpty()
            ? ui.row()
            : ui.row(
                    k.icon(Icons.GIT_BRANCH, 12).color(t.mutedForeground()),
                    k.text(branch, Type.XS)
                        .color(t.mutedForeground())
                        .fontFamily(t.fonts().mono())
                        .maxLines(1)
                        .maxWidth(t.space(30)))
                .gap(t.space(1))
                .align(Align.CENTER);
    return ProjectSessions.shaped(
            k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    lead, (selected ? label.fontWeight(FontWeight.MEDIUM) : label).grow(1), chip)),
            k)
        .onPress(new Projects.Open(folder))
        .onContextMenu(a -> new Menus.ShowMenu(new Menus.Project(folder, root), a));
  }

  /**
   * The shown session's provider: its name, and its host under it; pressing it opens the AI
   * settings.
   */
  private static Node<Pad.Msg> provider(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var h = m.harness();
    var running = h.layout().chat().running();
    boolean known = h.ready() && !running.name().isBlank();
    var name = known ? running.name() : "No model set up";
    var host = running.host();
    var said = !known ? "Set one up in Settings" : host.equals(name) ? "" : host;
    var lines = new ArrayList<Node<Pad.Msg>>();
    lines.add(k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).color(look.ink()).maxLines(1));
    if (!said.isEmpty()) {
      lines.add(k.text(said, Type.XS).color(look.muted()).maxLines(1));
    }
    var row =
        k.item(
                Kit.Size.LG,
                false,
                List.of(
                    k.slot(k.icon(Icons.SPARKLES, 15).color(look.ink())),
                    new Node.Box<Pad.Msg>(Axis.COLUMN, lines, Style.empty(), List.of()).grow(1),
                    k.icon(Icons.SETTINGS, 13).color(look.muted())))
            .height(t.space(11) * t.textScale())
            .onPress(new Settings.Show(Settings.Section.MODEL))
            .tooltip("Open " + name + "'s settings")
            .access(Access.of(Role.BUTTON).label(said.isEmpty() ? name : name + ", " + said));
    return ui.column(row).padding(Insets.symmetric(t.space(2), t.space(2)));
  }

  // ---- menus ------------------------------------------------------------------------------------

  /** The menu of a session's row. */
  static List<MenuEntry<Pad.Msg>> rowMenu(Pad.Model m, Menus.SidebarRow r) {
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    var side = m.projects().sidebar();
    boolean pinned = side.pinned(r.key(), r.file());
    var h = m.harness();
    var live = r.live() >= 0 && r.live() < h.sessions().size() ? h.sessions().get(r.live()) : null;
    if (live != null && live.id().equals(r.key())) {
      out.add(
          MenuEntry.<Pad.Msg>item("Rename…", new Harness.RenameSession(live.id()))
              .icon(Icons.PENCIL));
    } else {
      out.add(MenuEntry.<Pad.Msg>item("Open", new Harness.Reopen(r.file())).icon(Icons.HISTORY));
    }
    out.add(
        MenuEntry.<Pad.Msg>item(pinned ? "Unpin" : "Pin", new Pin(r.key(), r.file(), !pinned))
            .icon(Icons.PIN));
    out.add(MenuEntry.<Pad.Msg>item("Copy Session ID", new CopyId(r.key())).icon(Icons.COPY));
    out.add(MenuEntry.separator());
    var alert =
        live != null && live.id().equals(r.key())
            ? new Alerts.Alert(
                "Delete this session?",
                "Its conversation and what the agent remembers of it are deleted; the files it"
                    + " changed stay as they are.",
                "Delete",
                new Menus.DeleteSession(r.live()))
            : new Alerts.Alert(
                "Delete this session?",
                "Its conversation and what the agent remembers of it are deleted; the files it"
                    + " changed stay as they are.",
                "Delete",
                new DeleteKept(r.file()));
    out.add(
        MenuEntry.<Pad.Msg>item("Delete…", new Alerts.Ask(alert))
            .icon(Icons.TRASH)
            .destructive()
            .enabled(live == null || !live.busy()));
    return out;
  }

  /** The filter menu: each filter, the chosen one checked. */
  static List<MenuEntry<Pad.Msg>> filterMenu(Pad.Model m) {
    var chosen = m.projects().sidebar().filter();
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    for (var f : SessionRows.Filter.values()) {
      var row = MenuEntry.<Pad.Msg>item(f.label(), new SetFilter(f));
      out.add(row.checked(f == chosen));
    }
    return out;
  }

  /** The Bots menu: each bot, which a press edits, then New Bot. */
  static List<MenuEntry<Pad.Msg>> botsMenu(Pad.Model m) {
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    for (var b : Crews.bots(m).bots()) {
      out.add(
          MenuEntry.<Pad.Msg>item(b.name(), new Crews.EditBot(b.id()))
              .icon(Icons.BOT)
              .detail(Crews.short_(b)));
    }
    if (!out.isEmpty()) {
      out.add(MenuEntry.separator());
    }
    out.add(MenuEntry.<Pad.Msg>item("New Bot…", new Crews.NewBot()).icon(Icons.PLUS));
    return out;
  }
}
