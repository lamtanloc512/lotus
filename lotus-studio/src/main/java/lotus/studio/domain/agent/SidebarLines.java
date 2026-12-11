package lotus.studio.domain.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Services;
import lotus.studio.domain.Studio;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.pickers.PickerRules;
import lotus.studio.domain.settings.Setting;

/**
 * The rows of the Agent view's sidebar (ADR 0124) as values: the places, the sessions that wait
 * for the user, the projects with their sessions under a search and a filter, and the provider at
 * the bottom. Equal values draw equal rows, so a row is drawn again only when what it shows
 * changes. Pure functions of the state.
 *
 * <p>A project's sessions ({@link #sessions}) are those the search and the filter keep, pinned
 * first then newest ({@link SessionRows#ordered}), each started session under the one that started
 * it ({@link SessionRows#nested}) unless that one is folded; the latest {@link
 * ProjectSessions#SHOWN} (or {@link ProjectSessions#MORE}) at the top level, then Show more or Show
 * less.
 */
public final class SidebarLines {

  private SidebarLines() {}

  /** A row of the sidebar's lists, as a value: equal values draw equal rows. */
  public sealed interface Line
      permits Place, NeedsHeader, Needs, ProjectRow, SessionLine, MoreLine, NoMatch {
    /** Its identity among the rows. */
    String key();
  }

  /** The kinds of place, in the sidebar's order. */
  public enum Where {
    REVIEW("Review changes"),
    SETUP("Skills & MCP"),
    BOTS("Bots"),
    SETTINGS("Settings");

    private final String label;

    Where(String label) {
      this.label = label;
    }

    /** What the sidebar calls it. */
    public String label() {
      return label;
    }
  }

  /** A place, selected while it is shown. */
  public record Place(Where where, boolean selected) implements Line {
    @Override
    public String key() {
      return "place:" + where.name().toLowerCase(Locale.ROOT);
    }
  }

  /** The heading of the sessions that wait for the user. */
  public record NeedsHeader(int count) implements Line {
    @Override
    public String key() {
      return "needs";
    }
  }

  /** A session that waits for the user: pressing it shows it, at the card that waits. */
  public record Needs(String id, String title, String project, String age) implements Line {
    @Override
    public String key() {
      return "needs:" + id;
    }
  }

  /** A project, with its branch; {@code open} when its sessions are listed under it. */
  public record ProjectRow(Path root, String name, String branch, boolean selected, boolean open)
      implements Line {
    @Override
    public String key() {
      return root.toString();
    }
  }

  /**
   * A session's row.
   *
   * @param project the project it is listed under
   * @param id its id, which names its file
   * @param title its title
   * @param age how long ago it was last written, or {@code ""}
   * @param status its mark
   * @param pinned the user pinned it
   * @param selected it is the one shown
   * @param depth how many sessions started it, among those listed
   * @param children how many sessions it started that are listed
   * @param folded its children are folded away
   * @param running how many of those it started, and theirs, run now
   * @param hot the pointer is on it, or its menu is open: its pin and menu buttons show
   * @param live it is open in this run; one that is not is kept on disk only
   */
  public record SessionLine(
      Path project,
      String id,
      String title,
      String age,
      SessionRows.Status status,
      boolean pinned,
      boolean selected,
      int depth,
      int children,
      boolean folded,
      int running,
      boolean hot,
      boolean live)
      implements Line {
    @Override
    public String key() {
      return "session:" + project + ":" + id;
    }

    /** This row with the pointer on it, or off it. */
    public SessionLine hot(boolean on) {
      return on == hot
          ? this
          : new SessionLine(
              project, id, title, age, status, pinned, selected, depth, children, folded, running,
              on, live);
    }

    /** What a screen reader says of it: its title, how it stands, and its pin. */
    public String label() {
      var said =
          switch (status) {
            case RUNNING -> ", running";
            case WAITING -> ", waiting for you";
            case UNSEEN -> ", new reply";
            case IDLE -> "";
          };
      return title + said + (pinned ? ", pinned" : "");
    }
  }

  /** Show more, or Show less, of a project's sessions. */
  public record MoreLine(Path project, boolean more) implements Line {
    @Override
    public String key() {
      return "more:" + project;
    }
  }

  /** Nothing the search or the filter keeps. */
  public record NoMatch(String said) implements Line {
    @Override
    public String key() {
      return "no-match";
    }
  }

  /**
   * The provider of the shown session, as the bottom of the sidebar names it.
   *
   * @param name the provider's name, or "No model set up"
   * @param said its host under the name, a hint when none is set up, or {@code ""}
   */
  public record Provider(String name, String said) {}

  /** The places, the one shown selected. */
  public static List<Place> places(Studio s) {
    var menu = s.menu().map(ContextMenu::target).orElse(null);
    var page = s.settingsPage().map(p -> p.section()).orElse(null);
    var out = new ArrayList<Place>(Where.values().length);
    for (var w : Where.values()) {
      boolean on =
          switch (w) {
            case REVIEW -> s.review().isPresent();
            case SETUP -> page == Setting.Section.SETUP;
            case BOTS -> menu instanceof ContextMenu.SidebarBots;
            case SETTINGS -> page != null && page != Setting.Section.SETUP;
          };
      out.add(new Place(w, on));
    }
    return out;
  }

  /** The sessions that wait for the user, newest first, under their heading; none when none do. */
  public static List<Line> needs(Studio s) {
    var a = s.agent();
    var lib = a.library();
    var items = new ArrayList<SessionRows.Item>();
    for (var session : a.sessions()) {
      if (session.phase() == Session.Phase.ASKING) {
        items.add(
            new SessionRows.Item(
                session.id(),
                session.title(),
                lib.at(session.id()).orElse(Long.MAX_VALUE),
                SessionRows.Status.WAITING,
                false,
                Optional.empty()));
      }
    }
    if (items.isEmpty()) {
      return List.of();
    }
    var project = s.folder().root().map(r -> name(project(s, r))).orElse("");
    var out = new ArrayList<Line>(items.size() + 1);
    out.add(new NeedsHeader(items.size()));
    for (var i : SessionRows.needsYou(items)) {
      out.add(
          new Needs(
              i.key(),
              i.title(),
              project,
              i.at() == Long.MAX_VALUE ? "" : SessionAge.of(lib.now(), i.at())));
    }
    return out;
  }

  /**
   * The projects as rows, the open folder's first when the list does not hold it, its sessions
   * under it ({@link #sessions}). While a search or a filter narrows them, a project none of whose
   * sessions it keeps is left out, and when none is left a row says so.
   */
  public static List<Line> projects(Studio s) {
    var root = s.folder().root();
    var p = s.pickers();
    var side = p.sidebar();
    var projects = new ArrayList<>(p.projects());
    var active = root.map(r -> project(s, r));
    if (active.isPresent() && !projects.contains(active.get())) {
      projects.addFirst(active.get());
    }
    var rows = new ArrayList<Line>();
    for (var project : projects) {
      boolean open = active.isPresent() && active.get().equals(project);
      var sessions = open ? sessions(s, project) : List.<Line>of();
      if (side.narrowed() && sessions.isEmpty()) {
        continue;
      }
      var branch = open ? PickerRules.branch(s).orElse("") : "";
      boolean selected = open || root.isPresent() && root.get().equals(project);
      rows.add(new ProjectRow(project, name(project), branch, selected, open));
      rows.addAll(sessions);
    }
    if (side.narrowed() && rows.isEmpty()) {
      rows.add(new NoMatch("No sessions match."));
    }
    return rows;
  }

  /** Project {@code project}'s session rows, with Show more or Show less when it has more. */
  public static List<Line> sessions(Studio s, Path project) {
    var a = s.agent();
    var side = s.pickers().sidebar();
    var all = ProjectSessions.latest(a, Integer.MAX_VALUE).entries();
    var items = new ArrayList<SessionRows.Item>(all.size());
    var byId = new HashMap<String, ProjectSessions.Entry>();
    for (var e : all) {
      var status =
          e.live()
              ? a.find(e.id()).map(side::status).orElse(SessionRows.Status.IDLE)
              : SessionRows.Status.IDLE;
      var parent =
          e.live() ? Optional.ofNullable(side.spawned().get(e.id())) : Optional.<String>empty();
      items.add(
          new SessionRows.Item(e.id(), e.title(), e.at(), status, side.pinned(e.id()), parent));
      byId.put(e.id(), e);
    }
    var kept = SessionRows.searched(SessionRows.filtered(items, side.filter()), side.query());
    var trees = SessionRows.nested(SessionRows.ordered(kept));
    boolean more = a.open(Agent.sessions(project), false);
    int n = ProjectSessions.shown(trees.size(), more);
    var hot = side.hot().orElse("");
    var menu =
        s.menu()
            .map(ContextMenu::target)
            .filter(t -> t instanceof ContextMenu.SidebarRow)
            .map(t -> ((ContextMenu.SidebarRow) t).id())
            .orElse("");
    var at =
        new Placing(project, byId, side, a.library().now(), a.session().id(), hot, menu);
    var out = new ArrayList<Line>();
    for (int i = 0; i < n; i++) {
      add(trees.get(i), 0, at, out);
    }
    if (trees.size() > ProjectSessions.SHOWN) {
      out.add(new MoreLine(project, more));
    }
    return out;
  }

  private record Placing(
      Path project,
      Map<String, ProjectSessions.Entry> byId,
      SessionSidebar side,
      long now,
      String current,
      String hot,
      String menu) {}

  private static void add(SessionRows.Tree tree, int depth, Placing at, List<Line> out) {
    var i = tree.item();
    var e = at.byId().get(i.key());
    boolean folded = at.side().folded().contains(i.key());
    var line =
        new SessionLine(
            at.project(),
            e.id(),
            e.title(),
            e.at() == Long.MAX_VALUE ? "" : SessionAge.of(at.now(), e.at()),
            i.status(),
            i.pinned(),
            e.live() && e.id().equals(at.current()),
            depth,
            tree.children().size(),
            folded,
            tree.running(),
            false,
            e.live());
    out.add(line.hot(at.hot().equals(line.key()) || at.menu().equals(e.id())));
    if (!folded) {
      for (var c : tree.children()) {
        add(c, depth + 1, at, out);
      }
    }
  }

  /**
   * The provider the sessions run on: its name, and its host under it unless the name says it;
   * "No model set up" while no model can run.
   */
  public static Provider provider(Studio s) {
    var m = Model.of(s.settings());
    var name = name(m);
    if (!s.agent().ready() || name.isBlank()) {
      return new Provider("No model set up", "Set one up in Settings");
    }
    var host = AgentSettings.host(m.provider(), m.baseUrl());
    return new Provider(name, host.equals(name) ? "" : host);
  }

  /** What a provider of {@code m} is called: the command line's name, else its named service. */
  static String name(Model m) {
    return switch (m.provider()) {
      case CODEX -> "Codex";
      case CLAUDE_CODE -> "Claude Code";
      case OPENCODE -> "OpenCode";
      default ->
          Services.of(m.provider(), m.baseUrl())
              .map(Services.Service::name)
              .orElse(AgentSettings.host(m.provider(), m.baseUrl()));
    };
  }

  /** The project the sessions of folder {@code root} are listed under. */
  private static Path project(Studio s, Path root) {
    var p = s.pickers();
    return ProjectSessions.project(p.projects(), p.owner(), root);
  }

  private static String name(Path p) {
    return p.getFileName() == null ? p.toString() : p.getFileName().toString();
  }
}
