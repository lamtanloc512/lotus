package lotus.pad;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.SessionCodec;
import lotus.api.Access;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Role;
import lotus.kit.ChatLook;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.agent.Bots;
import lotus.pad.agent.SessionList;
import lotus.pad.agent.SessionRows;
import lotus.pad.text.Memo;

/**
 * The sessions under each project in the Agent view's sidebar (ADR 0114, ADR 0124): those of this
 * run and those kept from earlier runs, the ones History lists, pinned first, then newest, each a
 * row with its mark, its title and its age, and a session another started under that one. A project
 * shows its latest {@link #SHOWN}, and up to {@link #MORE} when the user asks; History reaches the
 * rest. Pure: the kept ones are worked out once per listing, each row is a value ({@link
 * SessionLine}) drawn again only when it changes.
 */
final class ProjectSessions {

  private ProjectSessions() {}

  /** How many sessions a project shows until the user asks for more. */
  static final int SHOWN = 8;

  /** The most sessions a project shows. */
  static final int MORE = 40;

  /** A row's height in the sidebar, before the workbench's text scale, and its corners. */
  static final float ROW_HEIGHT = 32, ROW_RADIUS = 12;

  /** {@code row} as tall and as round as a row of the sidebar. */
  static Node.Box<Pad.Msg> shaped(Node.Box<Pad.Msg> row, Kit<Pad.Msg> k) {
    return row.height(ROW_HEIGHT * k.theme().textScale()).radius(ROW_RADIUS);
  }

  /** The size of a session's age. */
  static final float AGE_SIZE = 11;

  /**
   * One session of a project.
   *
   * @param key what tells it apart among the project's rows: its id in this run, else its file
   * @param title its title
   * @param at when it was last written (milliseconds since 1970); {@link Long#MAX_VALUE} for one of
   *     this run not written yet, which is the newest
   * @param open what pressing it sends
   * @param live its index among the harness's sessions, or {@code -1} for one kept on disk
   * @param file the file it is kept in, or {@code ""} while not known (a session of this run that
   *     was not read back from one)
   */
  record Entry(String key, String title, long at, Pad.Msg open, int live, String file) {}

  /**
   * What is kept on disk and not open in this run: by project, newest first, and when each file was
   * written.
   */
  record Kept(Map<Path, List<Entry>> byProject, Map<String, Long> written) {}

  private record KeptKey(
      HarnessView.Same stored,
      HarnessView.Same files,
      HarnessView.Same roots,
      HarnessView.Same git) {}

  private static final Memo<KeptKey, Kept> KEPT = new Memo<>(4, 4, k -> 1);

  /** {@link #kept(Harness.Library, Projects.State)}, worked out once per listing. */
  static Kept kept(Pad.Model m) {
    var lib = m.harness().library();
    var p = m.projects();
    return KEPT.get(
        new KeptKey(
            new HarnessView.Same(lib.stored()),
            new HarnessView.Same(lib.files()),
            new HarnessView.Same(p.roots()),
            new HarnessView.Same(p.git())),
        x -> kept(lib, p));
  }

  /**
   * The sessions {@code library} lists from earlier runs and not open in this one, under the
   * project of {@code projects} each worked in, newest first. A file that cannot be read, or one of
   * no project on the list, is left to History.
   */
  static Kept kept(Harness.Library library, Projects.State projects) {
    var open = new HashSet<>(library.files().values());
    var byProject = new HashMap<Path, List<Entry>>();
    var written = new HashMap<String, Long>();
    for (var e : SessionList.newestFirst(library.stored())) {
      if (!(e.summary() instanceof Result.Ok<SessionCodec.Summary>(var x))) {
        continue;
      }
      written.put(e.file(), x.saved());
      if (open.contains(e.file())) {
        continue;
      }
      Path root;
      try {
        root = Path.of(x.root());
      } catch (InvalidPathException bad) {
        continue;
      }
      projects
          .owner(root)
          .ifPresent(project ->
              byProject
                  .computeIfAbsent(project, k -> new ArrayList<>())
                  .add(
                      new Entry(
                          e.file(),
                          x.title(),
                          x.saved(),
                          new Harness.Reopen(e.file()),
                          -1,
                          e.file())));
    }
    byProject.replaceAll((k, v) -> List.copyOf(v));
    return new Kept(Map.copyOf(byProject), Map.copyOf(written));
  }

  /**
   * Project {@code project}'s sessions, newest first: those of this run that work in it or in one
   * of its worktrees, then with them those kept from earlier runs; all of them, unbounded.
   */
  static List<Entry> of(Pad.Model m, Path project) {
    var h = m.harness();
    var lib = h.library();
    var kept = kept(m);
    var live = new ArrayList<Entry>();
    var sessions = h.sessions();
    for (int i = 0; i < sessions.size(); i++) {
      var s = sessions.get(i);
      var root = h.layout().root(s.id(), m.root());
      if (!m.projects().owner(root).orElse(root).equals(project)) {
        continue;
      }
      var at = lib.keptAt().get(s.id());
      if (at == null) {
        var written = lib.files().get(s.id());
        at = written == null ? null : kept.written().get(written);
      }
      var file = lib.files().get(s.id());
      live.add(
          new Entry(
              s.id(),
              s.title(),
              at == null ? Long.MAX_VALUE : at,
              new Harness.PickSession(i),
              i,
              file == null ? "" : file));
    }
    live.sort(Comparator.comparingLong(Entry::at).reversed());
    var earlier = kept.byProject().getOrDefault(project, List.of());
    var out = new ArrayList<Entry>(live.size() + earlier.size());
    int a = 0;
    int b = 0;
    while (a < live.size() || b < earlier.size()) {
      if (b >= earlier.size() || a < live.size() && live.get(a).at() >= earlier.get(b).at()) {
        out.add(live.get(a++));
      } else {
        out.add(earlier.get(b++));
      }
    }
    return out;
  }

  /** How many of {@code all} top-level sessions a project shows, {@code more} when asked. */
  static int shown(int all, boolean more) {
    return Math.min(all, more ? MORE : SHOWN);
  }

  /**
   * A session's row.
   *
   * @param project the project it is listed under
   * @param id its key among the project's sessions ({@link Entry#key})
   * @param file the file it is kept in, or {@code ""}
   * @param title its title
   * @param age how long ago it was last written, or {@code ""}
   * @param status its mark
   * @param pinned the user pinned it
   * @param selected it is the one shown
   * @param depth how many sessions started it, among those listed
   * @param children how many sessions it started that are listed
   * @param folded its children are folded away
   * @param running how many of those it started, and theirs, run now
   * @param hot the pointer is on it: its pin and menu buttons show
   * @param open what pressing it sends
   * @param live its index among the harness's sessions, or {@code -1}
   */
  record SessionLine(
      Path project,
      String id,
      String file,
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
      Pad.Msg open,
      int live)
      implements Sidebar.Line {
    @Override
    public String key() {
      return "session:" + project + ":" + id;
    }
  }

  /** Show more, or Show less, of a project's sessions. */
  record MoreLine(Path project, boolean more) implements Sidebar.Line {
    @Override
    public String key() {
      return "more:" + project;
    }
  }

  /**
   * Project {@code project}'s session rows: those the sidebar's search and filter keep, pinned
   * first then newest ({@link SessionRows#ordered}), each started session under the one that
   * started it ({@link SessionRows#nested}) unless that one is folded; the latest {@link #SHOWN}
   * (or {@link #MORE}) at the top level, then "Show more" or "Show less" when there are more than
   * {@link #SHOWN}.
   */
  static List<Sidebar.Line> lines(Pad.Model m, Path project) {
    var h = m.harness();
    var side = m.projects().sidebar();
    var all = of(m, project);
    var spawned = h.layout().bots().spawned();
    var items = new ArrayList<SessionRows.Item>(all.size());
    var byKey = new HashMap<String, Entry>();
    for (var e : all) {
      var status =
          e.live() >= 0
              ? Sidebar.status(h.sessions().get(e.live()), side.unseen())
              : SessionRows.Status.IDLE;
      var parent =
          e.live() >= 0
              ? Optional.ofNullable(spawned.get(e.key())).map(Bots.Spawned::parent)
              : Optional.<String>empty();
      items.add(
          new SessionRows.Item(
              e.key(), e.title(), e.at(), status, side.pinned(e.key(), e.file()), parent));
      byKey.put(e.key(), e);
    }
    var kept = SessionRows.searched(SessionRows.filtered(items, side.filter()), side.query());
    var trees = SessionRows.nested(SessionRows.ordered(kept));
    var flip = Chat.sessions(project);
    boolean more = h.layout().chat().open(flip, false);
    int n = shown(trees.size(), more);
    long now = h.library().listedAt();
    var current = h.session().id();
    var hot = side.hot().orElse("");
    var menu =
        m.menu()
            .map(Menus.Menu::target)
            .filter(t -> t instanceof Menus.SidebarRow)
            .map(t -> ((Menus.SidebarRow) t).key())
            .orElse("");
    var out = new ArrayList<Sidebar.Line>();
    for (int i = 0; i < n; i++) {
      add(trees.get(i), 0, project, byKey, side, now, current, hot, menu, out);
    }
    if (trees.size() > SHOWN) {
      out.add(Sidebar.intern(new MoreLine(project, more)));
    }
    return out;
  }

  private static void add(
      SessionRows.Tree tree,
      int depth,
      Path project,
      Map<String, Entry> byKey,
      Sidebar.State side,
      long now,
      String current,
      String hot,
      String menu,
      List<Sidebar.Line> out) {
    var i = tree.item();
    var e = byKey.get(i.key());
    boolean folded = side.folded().contains(i.key());
    var line =
        new SessionLine(
            project,
            e.key(),
            e.file(),
            e.title(),
            e.at() == Long.MAX_VALUE ? "" : SessionList.age(now, e.at()),
            i.status(),
            i.pinned(),
            e.live() >= 0 && e.key().equals(current),
            depth,
            tree.children().size(),
            folded,
            tree.running(),
            false,
            e.open(),
            e.live());
    boolean on = hot.equals(line.key()) || menu.equals(e.key());
    out.add(Sidebar.intern(on ? hot(line) : line));
    if (!folded) {
      for (var c : tree.children()) {
        add(c, depth + 1, project, byKey, side, now, current, hot, menu, out);
      }
    }
  }

  private static SessionLine hot(SessionLine l) {
    return new SessionLine(
        l.project(),
        l.id(),
        l.file(),
        l.title(),
        l.age(),
        l.status(),
        l.pinned(),
        l.selected(),
        l.depth(),
        l.children(),
        l.folded(),
        l.running(),
        true,
        l.open(),
        l.live());
  }

  /** A session's age, small and muted. */
  static Node.Text<Pad.Msg> age(String age, Kit<Pad.Msg> k) {
    var t = k.theme();
    return k.text(age, Type.XS)
        .fontSize(AGE_SIZE * t.textScale())
        .color(ChatLook.of(t).muted())
        .noWrap();
  }

  /** The mark of a session that {@code status} says how it stands. */
  static Node<Pad.Msg> mark(SessionRows.Status status, Kit<Pad.Msg> k) {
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
  static Node<Pad.Msg> row(SessionLine r, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var parts = new ArrayList<Node<Pad.Msg>>();
    if (r.depth() > 0) {
      parts.add(ui.row().width(INDENT * r.depth() * t.textScale()));
    }
    if (r.children() > 0) {
      parts.add(
          k.iconButton(
              r.folded() ? Icons.CHEVRON_RIGHT : Icons.CHEVRON_DOWN,
              new Sidebar.Fold(r.id()),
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
    var menu = new Menus.SidebarRow(r.project(), r.id(), r.file(), r.live());
    if (r.hot()) {
      parts.add(
          k.iconButton(
              Icons.PIN,
              new Sidebar.Pin(r.id(), r.file(), !r.pinned()),
              Kit.Size.XS,
              r.pinned() ? "Unpin" : "Pin"));
      parts.add(
          k.iconMenuButton(Icons.ELLIPSIS, at -> new Menus.ShowMenu(menu, at), Kit.Size.XS)
              .tooltip("More"));
    } else if (r.pinned()) {
      parts.add(k.icon(Icons.PIN, 12).color(look.muted()));
    }
    var key = r.key();
    var row =
        shaped(k.item(Kit.Size.DEFAULT, false, parts), k)
            .onPress(r.open())
            .onHoverChange(over -> new Sidebar.Hover(key, over))
            .onContextMenu(a -> new Menus.ShowMenu(menu, a))
            .access(Access.of(Role.BUTTON).label(label(r)));
    return Sidebar.selected(row, r.selected(), k);
  }

  private static String label(SessionLine r) {
    var status =
        switch (r.status()) {
          case RUNNING -> ", running";
          case WAITING -> ", waiting for you";
          case UNSEEN -> ", new reply";
          case IDLE -> "";
        };
    return r.title() + status + (r.pinned() ? ", pinned" : "");
  }

  /** The row that shows more of a project's sessions, or fewer. */
  static Node<Pad.Msg> more(MoreLine l, Kit<Pad.Msg> k) {
    var t = k.theme();
    var label = l.more() ? "Show less" : "Show more";
    return shaped(
            k.item(
                Kit.Size.DEFAULT,
                false,
                List.of(
                    k.slot(k.ui().row()),
                    k.text(label, Type.SM).color(ChatLook.of(t).muted()).maxLines(1))),
            k)
        .onPress(new Harness.Flip(Chat.sessions(l.project())));
  }

  /** How far a started session's row is indented under the one that started it, per level. */
  static final float INDENT = 16;
}
