package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Axis;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Position;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.api.Viewport;
import lotus.kit.Hue;
import lotus.kit.Kit;
import lotus.pad.agent.Bots;
import lotus.pad.agent.SessionStore;
import lotus.pad.agent.TabGroups;
import lotus.pad.files.Disk;
import lotus.pad.lsp.Library;
import lotus.process.ProcessPort;

/**
 * A window as the user left it, for the next launch on the same folder (workspace restore, as Zed
 * and VS Code do): the agent's session tabs and the active one, what the main area shows, the
 * sidebar's page, the right panel, the editor's tabs in order with their panes, each file's caret,
 * scroll and closed folds, and the terminals' folders.
 *
 * <p>A pure value. {@link #of} reads one off the model, {@link #apply} puts one back; {@link
 * #encode} and {@link #decode} are its text, kept at {@code ~/.lotuspad/workspaces/<hash of the
 * folder>.workspace} through {@link HotExit.Backups}. Laws: {@code decode(encode(w))} is {@code w};
 * lines a reader does not know are ignored, so an older Lotuspad reads a newer file; decoding any
 * text returns a {@link Result}, never throws.
 *
 * <p>Not kept: dialogs (diffs, results, Settings), a terminal's process or text, a session's
 * conversation beyond its own file ({@link SessionStore}), the right panel's folds.
 *
 * @param agent the main area shows the conversation, not the editor
 * @param sidebar the sidebar is open
 * @param page which page the sidebar shows
 * @param right the right-hand panel is open
 * @param sessions the session tabs, in order
 * @param session the shown session's place in {@code sessions}, or -1
 * @param files the editor's tabs that are files, in order
 * @param active the shown tab's place in {@code files}, or -1
 * @param panes the split panes, when there is more than one
 * @param terminal the terminal panel is open
 * @param shells the folders of the terminals' shells, in order
 * @param shell the shown shell's place in {@code shells}, or -1
 * @param git how the git page lists and groups the changes
 * @param docked the files in the panel under the editor area, as places in {@code files}, in order
 * @param dockShown the one the panel shows, a place in {@code files}, or -1 (its terminal)
 * @param otherRight the right-hand panel is open in the view not shown (Agent or Editor)
 * @param terms the editor's tabs that show a terminal, in order: their places come after {@code
 *     files}' (a pane, the shown tab and the panel name a terminal's tab as {@code files.size()}
 *     plus its place here)
 * @param terminalHeight how tall the terminal panel is, or 0 when not known (the settings' height)
 * @param pins the files of the sessions pinned first in the Agent view's sidebar ({@link Sidebar}),
 *     sorted
 * @param search what the sidebar's Search page was asked: its query and file filters
 */
record Workspace(
    boolean agent,
    boolean sidebar,
    Page page,
    boolean right,
    List<SessionTab> sessions,
    int session,
    List<FileTab> files,
    int active,
    Optional<Pane> panes,
    boolean terminal,
    List<Path> shells,
    int shell,
    GitLook git,
    List<Integer> docked,
    int dockShown,
    boolean otherRight,
    List<TermTab> terms,
    float terminalHeight,
    List<String> pins,
    Searched search) {

  /** No session pinned in the sidebar and nothing asked of the Search page. */
  Workspace(
      boolean agent,
      boolean sidebar,
      Page page,
      boolean right,
      List<SessionTab> sessions,
      int session,
      List<FileTab> files,
      int active,
      Optional<Pane> panes,
      boolean terminal,
      List<Path> shells,
      int shell,
      GitLook git,
      List<Integer> docked,
      int dockShown,
      boolean otherRight,
      List<TermTab> terms,
      float terminalHeight) {
    this(
        agent,
        sidebar,
        page,
        right,
        sessions,
        session,
        files,
        active,
        panes,
        terminal,
        shells,
        shell,
        git,
        docked,
        dockShown,
        otherRight,
        terms,
        terminalHeight,
        List.of(),
        Searched.NONE);
  }

  /** Nothing asked of the Search page. */
  Workspace(
      boolean agent,
      boolean sidebar,
      Page page,
      boolean right,
      List<SessionTab> sessions,
      int session,
      List<FileTab> files,
      int active,
      Optional<Pane> panes,
      boolean terminal,
      List<Path> shells,
      int shell,
      GitLook git,
      List<Integer> docked,
      int dockShown,
      boolean otherRight,
      List<TermTab> terms,
      float terminalHeight,
      List<String> pins) {
    this(
        agent,
        sidebar,
        page,
        right,
        sessions,
        session,
        files,
        active,
        panes,
        terminal,
        shells,
        shell,
        git,
        docked,
        dockShown,
        otherRight,
        terms,
        terminalHeight,
        pins,
        Searched.NONE);
  }

  /** The terminal panel as tall as the settings say. */
  Workspace(
      boolean agent,
      boolean sidebar,
      Page page,
      boolean right,
      List<SessionTab> sessions,
      int session,
      List<FileTab> files,
      int active,
      Optional<Pane> panes,
      boolean terminal,
      List<Path> shells,
      int shell,
      GitLook git,
      List<Integer> docked,
      int dockShown,
      boolean otherRight,
      List<TermTab> terms) {
    this(
        agent,
        sidebar,
        page,
        right,
        sessions,
        session,
        files,
        active,
        panes,
        terminal,
        shells,
        shell,
        git,
        docked,
        dockShown,
        otherRight,
        terms,
        0);
  }

  /** No terminal in the editor area. */
  Workspace(
      boolean agent,
      boolean sidebar,
      Page page,
      boolean right,
      List<SessionTab> sessions,
      int session,
      List<FileTab> files,
      int active,
      Optional<Pane> panes,
      boolean terminal,
      List<Path> shells,
      int shell,
      GitLook git,
      List<Integer> docked,
      int dockShown,
      boolean otherRight) {
    this(
        agent,
        sidebar,
        page,
        right,
        sessions,
        session,
        files,
        active,
        panes,
        terminal,
        shells,
        shell,
        git,
        docked,
        dockShown,
        otherRight,
        List.of());
  }

  /** The right-hand panel closed in the view not shown. */
  Workspace(
      boolean agent,
      boolean sidebar,
      Page page,
      boolean right,
      List<SessionTab> sessions,
      int session,
      List<FileTab> files,
      int active,
      Optional<Pane> panes,
      boolean terminal,
      List<Path> shells,
      int shell,
      GitLook git,
      List<Integer> docked,
      int dockShown) {
    this(
        agent, sidebar, page, right, sessions, session, files, active, panes, terminal, shells,
        shell, git, docked, dockShown, false);
  }

  /** Nothing in the panel under the editor area. */
  Workspace(
      boolean agent,
      boolean sidebar,
      Page page,
      boolean right,
      List<SessionTab> sessions,
      int session,
      List<FileTab> files,
      int active,
      Optional<Pane> panes,
      boolean terminal,
      List<Path> shells,
      int shell,
      GitLook git) {
    this(
        agent, sidebar, page, right, sessions, session, files, active, panes, terminal, shells,
        shell, git, List.of(), -1);
  }

  /** What the sidebar shows. */
  enum Page {
    FILES,
    GIT,
    SEARCH,
    OUTLINE
  }

  /** How the git page lists its changes and groups them. */
  record GitLook(GitPanel.Listing listing, GitPanel.Grouping grouping) {
    GitLook {
      Objects.requireNonNull(listing, "listing");
      Objects.requireNonNull(grouping, "grouping");
    }

    /** As a window starts. */
    static final GitLook DEFAULT =
        new GitLook(GitPanel.State.EMPTY.listing(), GitPanel.State.EMPTY.grouping());
  }

  /**
   * What the sidebar's Search page was asked (ADR 0117): the query, and the globs of the files to
   * include and to exclude, each kept on one line ({@link #escaped}).
   */
  record Searched(String query, String include, String exclude) {
    Searched {
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(include, "include");
      Objects.requireNonNull(exclude, "exclude");
    }

    /** Nothing asked. */
    static final Searched NONE = new Searched("", "", "");
  }

  /**
   * A session tab: the file its conversation is kept in, empty while nothing was asked in it, the
   * model it runs on when it has its own ({@link Harness.Layout#picks}), the request written in its
   * composer and not sent, whether the tab group it heads is folded ({@code collapsed}), whether it
   * was taken out of its group ({@code apart}), and the name and colour the user gave the group it
   * heads ({@code name}, {@code hue}; ADR 0087).
   */
  record SessionTab(
      Optional<String> file,
      Optional<Model> model,
      Map<String, Bots.Override> bots,
      Optional<By> by,
      String draft,
      boolean collapsed,
      boolean apart,
      Optional<String> name,
      Optional<Hue> hue) {
    SessionTab {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(hue, "hue");
      name.ifPresent(n -> {
        line(n, "a group's name");
        if (n.isBlank() || !n.equals(n.strip())) {
          throw new IllegalArgumentException("not a group's name: " + n);
        }
      });
      Objects.requireNonNull(draft, "draft");
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(by, "by");
      file.ifPresent(f -> line(f, "a session file"));
      bots = Map.copyOf(new TreeMap<>(bots));
      bots.keySet()
          .forEach(b -> {
            if (!b.matches("[a-z0-9][a-z0-9-]{0,39}")) {
              throw new IllegalArgumentException("not a bot's id: " + b);
            }
          });
    }

    /** Heading no named or coloured tab group. */
    SessionTab(
        Optional<String> file,
        Optional<Model> model,
        Map<String, Bots.Override> bots,
        Optional<By> by,
        String draft,
        boolean collapsed,
        boolean apart) {
      this(file, model, bots, by, draft, collapsed, apart, Optional.empty(), Optional.empty());
    }

    /** Heading no folded tab group, and in its group if it has one. */
    SessionTab(
        Optional<String> file,
        Optional<Model> model,
        Map<String, Bots.Override> bots,
        Optional<By> by,
        String draft) {
      this(file, model, bots, by, draft, false, false);
    }

    /** With nothing written in its composer. */
    SessionTab(
        Optional<String> file,
        Optional<Model> model,
        Map<String, Bots.Override> bots,
        Optional<By> by) {
      this(file, model, bots, by, "");
    }

    /** With no bots of its own. */
    SessionTab(Optional<String> file, Optional<Model> model) {
      this(file, model, Map.of(), Optional.empty());
    }

    /** On the model new sessions take. */
    SessionTab(Optional<String> file) {
      this(file, Optional.empty());
    }
  }

  /** A session a bot runs: the place of the session tab that started it, and the bot's id. */
  record By(int parent, String bot) {
    By {
      if (parent < 0 || !bot.matches("[a-z0-9][a-z0-9-]{0,39}")) {
        throw new IllegalArgumentException("a session started by " + parent + " with " + bot);
      }
    }
  }

  /**
   * The model a session runs on: where requests go and what they ask for. No key: the keys are the
   * agent settings', where they are kept ({@link lotus.agent.scope.AgentSettings#sendingAs}).
   */
  record Model(
      AgentSettings.Provider provider, String address, String id, AgentSettings.Effort effort) {
    Model {
      Objects.requireNonNull(provider, "provider");
      Objects.requireNonNull(effort, "effort");
      line(address, "an address");
      line(id, "a model");
      if (address.contains(" ")) {
        throw new IllegalArgumentException("an address with a space: " + address);
      }
    }

    static Model of(AgentSettings s) {
      return new Model(s.provider(), s.baseUrl(), s.model(), s.effort());
    }

    /** Settings that send as this model, with the keys and sign-in of {@code now}. */
    AgentSettings settings(AgentSettings now) {
      return now.sendingAs(
          new AgentSettings(provider, "", id, address, effort, AgentSettings.Auth.KEY, Map.of()));
    }
  }

  /**
   * An editor tab that shows a terminal: the terminal's shell, by its place in {@link #shells},
   * where the tab was among the editor's tabs kept (files and terminals), its name, and whether it
   * is pinned.
   */
  record TermTab(int shell, int at, boolean pinned, String name) {
    TermTab {
      line(name, "a terminal's name");
      if (shell < 0 || at < 0) {
        throw new IllegalArgumentException("a terminal tab at a negative place");
      }
    }
  }

  /**
   * An editor tab that is a file.
   *
   * @param path where it lives
   * @param preview it is the preview tab
   * @param pinned it is pinned to the left
   * @param anchor where its selection started, an index into its text
   * @param caret where its caret is
   * @param view its top line and closed folds
   */
  record FileTab(Path path, boolean preview, boolean pinned, int anchor, int caret, Viewport view) {
    FileTab {
      line(path.toString(), "a path");
      if (anchor < 0 || caret < 0) {
        throw new IllegalArgumentException("a negative place in a file");
      }
      Objects.requireNonNull(view, "view");
    }

    /** The selection as the editor is asked for it. */
    TextRange range() {
      return new TextRange(Math.min(anchor, caret), Math.max(anchor, caret));
    }
  }

  /** The split panes: leaves hold places in {@code files}. */
  sealed interface Pane permits Leaf, Split {}

  /**
   * One pane: the files it holds, the one it shows ({@code -1}: none), and whether it has the
   * focus.
   */
  record Leaf(List<Integer> tabs, int shown, boolean focused) implements Pane {
    Leaf {
      tabs = List.copyOf(tabs);
    }
  }

  /** Two panes along {@code axis}; {@code ratio} is the first's share. */
  record Split(Axis axis, float ratio, Pane first, Pane second) implements Pane {
    Split {
      Objects.requireNonNull(axis, "axis");
      Objects.requireNonNull(first, "first");
      Objects.requireNonNull(second, "second");
      ratio = Float.isNaN(ratio) ? 0.5f : Math.max(Panes.MIN, Math.min(1 - Panes.MIN, ratio));
    }
  }

  Workspace {
    Objects.requireNonNull(page, "page");
    Objects.requireNonNull(panes, "panes");
    Objects.requireNonNull(git, "git");
    Objects.requireNonNull(search, "search");
    sessions = List.copyOf(sessions);
    files = List.copyOf(files);
    shells = List.copyOf(shells);
    shells.forEach(s -> line(s.toString(), "a folder"));
    int shellCount = shells.size();
    terms = List.copyOf(terms);
    terminalHeight = Float.isFinite(terminalHeight) && terminalHeight > 0 ? terminalHeight : 0;
    terms.forEach(t -> {
      if (t.shell() >= shellCount) {
        throw new IllegalArgumentException(
            "a terminal tab of shell " + t.shell() + " of " + shellCount);
      }
    });
    session = Math.clamp(session, sessions.isEmpty() ? -1 : 0, sessions.size() - 1);
    int tabs = sessions.size();
    sessions.forEach(t ->
        t.by()
            .ifPresent(b -> {
              if (b.parent() >= tabs) {
                throw new IllegalArgumentException(
                    "a session started by tab " + b.parent() + " of " + tabs);
              }
            }));
    int count = files.size() + terms.size();
    active = Math.clamp(active, count == 0 ? -1 : 0, count - 1);
    shell = Math.clamp(shell, shells.isEmpty() ? -1 : 0, shells.size() - 1);
    panes.ifPresent(p -> inside(p, count));
    docked = docked.stream().filter(i -> i >= 0 && i < count).distinct().toList();
    dockShown = docked.contains(dockShown) ? dockShown : -1;
    pins = pins.stream().sorted().distinct().toList();
    pins.forEach(f -> line(f, "a pinned session's file"));
  }

  /** Nothing open: the editor and the sidebar's files, as a window starts. */
  static final Workspace EMPTY =
      new Workspace(
          true,
          true,
          Page.FILES,
          false,
          List.of(),
          -1,
          List.of(),
          -1,
          Optional.empty(),
          false,
          List.of(),
          -1,
          GitLook.DEFAULT);

  private static void line(String text, String what) {
    if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
      throw new IllegalArgumentException(what + " with a line break: " + text);
    }
  }

  private static void inside(Pane p, int files) {
    switch (p) {
      case Leaf l -> {
        for (int t : l.tabs()) {
          if (t < 0 || t >= files) {
            throw new IllegalArgumentException("a pane holds file " + t + " of " + files);
          }
        }
        if (l.shown() != -1 && !l.tabs().contains(l.shown())) {
          throw new IllegalArgumentException("a pane shows a file it does not hold");
        }
      }
      case Split s -> {
        inside(s.first(), files);
        inside(s.second(), files);
      }
    }
  }

  // ---- reading a window
  // ----------------------------------------------------------------------------------

  /**
   * What {@code m} shows, as a workspace; {@code store} names the files sessions are kept in. Its
   * sessions are the folder's own ({@link Harness#projectTabs}): the tabs of other projects open in
   * the window are kept in their own folders' workspaces.
   */
  static Workspace of(Pad.Model m, SessionStore store) {
    var h = m.harness();
    var sessions = new ArrayList<SessionTab>();
    int shown = -1;
    var tabs = Harness.projectTabs(m);
    var placeOf = new HashMap<String, Integer>();
    for (var id : tabs) {
      if (h.byId(id).isPresent()) {
        placeOf.put(id, placeOf.size());
      }
    }
    var crew = h.layout().bots();
    for (var id : tabs) {
      var s = h.byId(id);
      if (s.isEmpty()) {
        continue;
      }
      if (id.equals(h.session().id())) {
        shown = sessions.size();
      }
      boolean kept = s.get().items().stream().anyMatch(i -> i instanceof Session.User);
      var model = h.layout().pick(id).filter(Workspace::plain).map(Model::of);
      var by =
          Optional.ofNullable(crew.spawned().get(id))
              .filter(x -> placeOf.containsKey(x.parent()))
              .map(x -> new By(placeOf.get(x.parent()), x.bot()));
      var groups = h.layout().groups();
      sessions.add(
          new SessionTab(
              kept ? Optional.of(Harness.file(h, id, store)) : Optional.empty(),
              model,
              crew.overrides().getOrDefault(id, Map.of()),
              by,
              h.drafts().getOrDefault(id, ""),
              groups.collapsed(id),
              groups.apart().contains(id),
              groups.name(id),
              groups.hue(id)));
    }
    var terminals = m.terminals();
    var shells = new ArrayList<Path>();
    var shellOf = new HashMap<Integer, Integer>(); // a terminal's id -> its place in shells
    int shellShown = -1;
    for (var t : terminals.tabs()) {
      if (t.shell() && t.folder().toString().indexOf('\n') < 0) {
        if (t.id() == terminals.active()) {
          shellShown = shells.size();
        }
        shellOf.put(t.id(), shells.size());
        shells.add(t.folder());
      }
    }
    var terms = new ArrayList<TermTab>();
    var termIds = new ArrayList<Integer>();
    var files = new ArrayList<FileTab>();
    var places = new HashMap<Integer, Integer>();
    int active = -1;
    var root = m.root().toAbsolutePath().normalize();
    int activeTerm = -1;
    for (var t : m.docs()) {
      if (t instanceof Pad.Term term && shellOf.containsKey(term.terminal())) {
        if (t.id() == m.tab().map(Pad.Tab::id).orElse(-1)) {
          activeTerm = terms.size();
        }
        termIds.add(t.id());
        terms.add(
            new TermTab(
                shellOf.get(term.terminal()),
                files.size() + terms.size(),
                term.pinned(),
                term.name().replace('\n', ' ').replace('\r', ' ')));
        continue;
      }
      var path = t.path();
      if (path.isEmpty()
          || path.get().toString().indexOf('\n') >= 0
          || path.get().toString().indexOf('\r') >= 0
          || !belongs(root, path.get())) {
        continue;
      }
      if (t.id() == m.tab().map(Pad.Tab::id).orElse(-1)) {
        active = files.size();
      }
      places.put(t.id(), files.size());
      var caret = t.asText().map(Pad.Doc::caret);
      files.add(
          new FileTab(
              path.get(),
              t.preview(),
              t.pinned(),
              caret.map(Position::anchor).orElse(0),
              caret.map(Position::index).orElse(0),
              m.live().views().getOrDefault(t.id(), Viewport.START)));
    }
    for (int k = 0; k < termIds.size(); k++) { // a terminal's tab is placed after the files
      places.put(termIds.get(k), files.size() + k);
    }
    if (activeTerm >= 0) {
      active = files.size() + activeTerm;
    }
    var page = page(m);
    var dock = m.panes().dock();
    var docked = dock.tabs().stream().filter(places::containsKey).map(places::get).toList();
    return new Workspace(
        h.view() == Harness.View.AGENT,
        m.sidebar(),
        page,
        h.layout().right(),
        sessions,
        shown,
        files,
        active,
        m.panes().split() ? panes(m.panes().root(), places, m.panes().focused()) : Optional.empty(),
        terminals.open(),
        shells,
        shellShown,
        new GitLook(m.projects().panel().listing(), m.projects().panel().grouping()),
        docked,
        places.getOrDefault(dock.shown(), -1),
        h.layout().otherRight(),
        terms,
        terminals.tabs().isEmpty() ? 0 : terminals.height(),
        pins(m, store),
        searched(ProjectSearch.state(m)));
  }

  /**
   * The files of the sessions pinned in the sidebar: a session of this run by the file it is kept
   * in, once it was asked something; a kept one while its file is still listed.
   */
  private static List<String> pins(Pad.Model m, SessionStore store) {
    var h = m.harness();
    var lib = h.library();
    var known = new HashSet<String>(lib.files().values());
    for (var e : lib.stored()) {
      known.add(e.file());
    }
    var out = new ArrayList<String>();
    for (var pin : m.projects().sidebar().pins()) {
      var live = h.byId(pin);
      if (live.isPresent()) {
        if (live.get().items().stream().anyMatch(i -> i instanceof Session.User)) {
          out.add(Harness.file(h, pin, store));
        }
      } else if (known.contains(pin)) {
        out.add(pin);
      }
    }
    return out;
  }

  /** What {@code s} was asked, as a workspace keeps it. */
  static Searched searched(ProjectSearch.State s) {
    return new Searched(s.query(), s.include(), s.exclude());
  }

  /**
   * Whether {@code s} can be written down: an address and a model on one line each, an address with
   * no space.
   */
  private static boolean plain(AgentSettings s) {
    return s.baseUrl().indexOf(' ') < 0
        && s.baseUrl().indexOf('\n') < 0
        && s.baseUrl().indexOf('\r') < 0
        && s.model().indexOf('\n') < 0
        && s.model().indexOf('\r') < 0;
  }

  /**
   * Whether the tab of {@code file} belongs to the workspace of the folder {@code root}: a file
   * inside it, or a library copy ({@link Library#holds}). A window that followed a session into
   * another folder keeps the tabs it had, but they are not written into this folder's workspace,
   * nor brought back with it.
   */
  static boolean belongs(Path root, Path file) {
    var at = root.toAbsolutePath().normalize();
    return file.toAbsolutePath().normalize().startsWith(at) || Library.holds(file);
  }

  /**
   * {@code p} for the tabs {@code places} names; leaves with none of them go, a split with one side
   * left is that side.
   */
  private static Optional<Pane> panes(Panes.Pane p, Map<Integer, Integer> places, int focused) {
    return switch (p) {
      case Panes.Leaf l -> {
        var tabs = l.tabs().stream().filter(places::containsKey).map(places::get).toList();
        yield tabs.isEmpty()
            ? Optional.empty()
            : Optional.of(
                new Leaf(
                    tabs,
                    places.containsKey(l.shown()) ? places.get(l.shown()) : tabs.getFirst(),
                    l.id() == focused));
      }
      case Panes.Split s -> {
        var a = panes(s.first(), places, focused);
        var b = panes(s.second(), places, focused);
        yield a.isPresent() && b.isPresent()
            ? Optional.of(new Split(s.axis(), s.ratio(), a.get(), b.get()))
            : a.isPresent() ? a : b;
      }
    };
  }

  // ---- the text
  // ------------------------------------------------------------------------------------------

  /** The first line of a workspace file: its format and version. */
  static final String HEADER = "lotuspad-workspace";

  /** The version {@link #encode} writes. */
  static final int VERSION = 1;

  /**
   * {@code w} as text: the header, then one line per fact, {@code key value...}. A path or file
   * name is the rest of its line. Pure.
   */
  static String encode(Workspace w) {
    var out = new StringBuilder(HEADER).append(' ').append(VERSION).append('\n');
    out.append("view ").append(w.agent() ? "agent" : "editor").append('\n');
    out.append("sidebar ")
        .append(w.sidebar() ? 1 : 0)
        .append(' ')
        .append(w.page().name().toLowerCase(Locale.ROOT))
        .append('\n');
    out.append("right ").append(w.right() ? 1 : 0).append('\n');
    if (w.otherRight()) {
      out.append("right-other 1\n");
    }
    out.append("git-view ")
        .append(w.git().listing().name().toLowerCase(Locale.ROOT))
        .append(' ')
        .append(w.git().grouping().name().toLowerCase(Locale.ROOT))
        .append('\n');
    out.append("session-shown ").append(w.session()).append('\n');
    for (var s : w.sessions()) {
      out.append("session ").append(s.file().orElse("-")).append('\n');
    }
    for (int i = 0; i < w.sessions().size(); i++) {
      var model = w.sessions().get(i).model();
      if (model.isPresent()) {
        var x = model.get();
        out.append("session-model ")
            .append(i)
            .append(' ')
            .append(x.provider().name())
            .append(' ')
            .append(x.effort().name())
            .append(' ')
            .append(x.address().isEmpty() ? "-" : x.address())
            .append(' ')
            .append(x.id())
            .append('\n');
      }
      for (var b : w.sessions().get(i).bots().entrySet()) {
        var o = b.getValue();
        out.append("session-bot ")
            .append(i)
            .append(' ')
            .append(b.getKey())
            .append(' ')
            .append(o.off() ? 1 : 0)
            .append(' ')
            .append(o.effort().map(Enum::name).orElse("-"))
            .append(' ')
            .append(o.model().orElse("-"))
            .append('\n');
      }
      var by = w.sessions().get(i).by();
      if (by.isPresent()) {
        out.append("session-by ")
            .append(i)
            .append(' ')
            .append(by.get().parent())
            .append(' ')
            .append(by.get().bot())
            .append('\n');
      }
      if (w.sessions().get(i).collapsed()) {
        out.append("session-group ").append(i).append(" collapsed\n");
      }
      if (w.sessions().get(i).apart()) {
        out.append("session-group ").append(i).append(" apart\n");
      }
      var groupName = w.sessions().get(i).name();
      if (groupName.isPresent()) {
        out.append("session-group ")
            .append(i)
            .append(" name ")
            .append(escaped(groupName.get()))
            .append('\n');
      }
      var hue = w.sessions().get(i).hue();
      if (hue.isPresent()) {
        out.append("session-group ")
            .append(i)
            .append(" hue ")
            .append(hue.get().name().toLowerCase(Locale.ROOT))
            .append('\n');
      }
      var draft = w.sessions().get(i).draft();
      if (!draft.isEmpty()) {
        out.append("session-draft ").append(i).append(' ').append(escaped(draft)).append('\n');
      }
    }
    for (var pin : w.pins()) {
      out.append("session-pin ").append(pin).append('\n');
    }
    out.append("file-shown ").append(w.active()).append('\n');
    for (var f : w.files()) {
      out.append("file ")
          .append(f.preview() ? 1 : 0)
          .append(' ')
          .append(f.pinned() ? 1 : 0)
          .append(' ')
          .append(f.anchor())
          .append(' ')
          .append(f.caret())
          .append(' ')
          .append(f.view().top())
          .append(' ')
          .append(
              f.view().folds().isEmpty()
                  ? "-"
                  : String.join(",", f.view().folds().stream().map(String::valueOf).toList()))
          .append(' ')
          .append(f.path())
          .append('\n');
    }
    w.panes().ifPresent(p -> pane(p, out));
    out.append("terminal ").append(w.terminal() ? 1 : 0).append('\n');
    out.append("shell-shown ").append(w.shell()).append('\n');
    for (var s : w.shells()) {
      out.append("shell ").append(s).append('\n');
    }
    if (w.terminalHeight() > 0) {
      out.append("terminal-height ").append(w.terminalHeight()).append('\n');
    }
    for (var t : w.terms()) {
      out.append("term ")
          .append(t.shell())
          .append(' ')
          .append(t.at())
          .append(' ')
          .append(t.pinned() ? 1 : 0)
          .append(' ')
          .append(t.name())
          .append('\n');
    }
    var asked = w.search();
    if (!asked.query().isEmpty()) {
      out.append("search-query ").append(escaped(asked.query())).append('\n');
    }
    if (!asked.include().isEmpty()) {
      out.append("search-include ").append(escaped(asked.include())).append('\n');
    }
    if (!asked.exclude().isEmpty()) {
      out.append("search-exclude ").append(escaped(asked.exclude())).append('\n');
    }
    if (!w.docked().isEmpty()) {
      out.append("dock ")
          .append(w.dockShown())
          .append(' ')
          .append(String.join(",", w.docked().stream().map(String::valueOf).toList()))
          .append('\n');
    }
    return out.toString();
  }

  /**
   * {@code text} on one line: a backslash, a line feed and a carriage return written as two
   * characters each.
   */
  static String escaped(String text) {
    return text.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
  }

  /** The text {@link #escaped} wrote: {@code unescaped(escaped(t))} is {@code t}. */
  static String unescaped(String line) {
    var out = new StringBuilder(line.length());
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c != '\\' || i + 1 == line.length()) {
        out.append(c);
        continue;
      }
      char next = line.charAt(++i);
      out.append(next == 'n' ? '\n' : next == 'r' ? '\r' : next);
    }
    return out.toString();
  }

  private static void pane(Pane p, StringBuilder out) {
    switch (p) {
      case Leaf l ->
          out.append("pane leaf ")
              .append(l.focused() ? 1 : 0)
              .append(' ')
              .append(l.shown())
              .append(' ')
              .append(
                  l.tabs().isEmpty()
                      ? "-"
                      : String.join(",", l.tabs().stream().map(String::valueOf).toList()))
              .append('\n');
      case Split s -> {
        out.append("pane split ")
            .append(s.axis().name())
            .append(' ')
            .append(s.ratio())
            .append('\n');
        pane(s.first(), out);
        pane(s.second(), out);
      }
    }
  }

  /**
   * The workspace {@code text} holds, or why it is not one. Lines it does not know are skipped,
   * whatever version the header says; a line it knows that cannot be read is an error. Pure; never
   * throws.
   */
  static Result<Workspace> decode(String text) {
    var lines = text.lines().toList();
    if (lines.isEmpty() || !lines.getFirst().startsWith(HEADER + " ")) {
      return Result.err("not a saved window");
    }
    try {
      Integer.parseInt(lines.getFirst().substring(HEADER.length() + 1).strip());
    } catch (NumberFormatException e) {
      return Result.err("a saved window of no known version: " + lines.getFirst());
    }
    boolean agent = true;
    boolean sidebar = true;
    var page = Page.FILES;
    boolean right = false;
    boolean otherRight = false;
    var git = GitLook.DEFAULT;
    var query = "";
    var include = "";
    var exclude = "";
    int session = -1;
    int active = -1;
    int shell = -1;
    boolean terminal = false;
    var sessions = new ArrayList<SessionTab>();
    var files = new ArrayList<FileTab>();
    var shells = new ArrayList<Path>();
    var terms = new ArrayList<TermTab>();
    float terminalHeight = 0;
    var models = new HashMap<Integer, Model>();
    var botsOf = new HashMap<Integer, Map<String, Bots.Override>>();
    var byOf = new HashMap<Integer, By>();
    var draftOf = new HashMap<Integer, String>();
    var collapsedAt = new HashSet<Integer>();
    var apartAt = new HashSet<Integer>();
    var nameAt = new HashMap<Integer, String>();
    var hueAt = new HashMap<Integer, Hue>();
    var pins = new ArrayList<String>();
    var panes = new ArrayList<String>();
    var docked = new ArrayList<Integer>();
    int dockShown = -1;
    int number = 1;
    try {
      for (var line : lines.subList(1, lines.size())) {
        number++;
        int space = line.indexOf(' ');
        var key = space < 0 ? line : line.substring(0, space);
        var rest = space < 0 ? "" : line.substring(space + 1);
        switch (key) {
          case "view" -> agent = !rest.strip().equals("editor");
          case "sidebar" -> {
            var words = rest.strip().split(" +");
            sidebar = words[0].equals("1");
            page = words.length > 1 ? pick(words[1]) : Page.FILES;
          }
          case "right" -> right = rest.strip().equals("1");
          case "right-other" -> otherRight = rest.strip().equals("1");
          case "git-view" -> {
            var words = rest.strip().split(" +");
            git =
                new GitLook(
                    pick(GitPanel.Listing.values(), words[0], git.listing()),
                    pick(
                        GitPanel.Grouping.values(),
                        words.length > 1 ? words[1] : "",
                        git.grouping()));
          }
          case "search-query" -> query = unescaped(rest);
          case "search-include" -> include = unescaped(rest);
          case "search-exclude" -> exclude = unescaped(rest);
          case "session-shown" -> session = Integer.parseInt(rest.strip());
          case "session" ->
              sessions.add(
                  new SessionTab(
                      rest.equals("-") || rest.isEmpty() ? Optional.empty() : Optional.of(rest)));
          case "file-shown" -> active = Integer.parseInt(rest.strip());
          case "file" -> files.add(file(rest));
          case "pane" -> panes.add(rest);
          case "terminal" -> terminal = rest.strip().equals("1");
          case "shell-shown" -> shell = Integer.parseInt(rest.strip());
          case "shell" -> shells.add(Path.of(rest));
          case "terminal-height" -> terminalHeight = Float.parseFloat(rest.strip());
          case "term" -> {
            var words = rest.split(" ", 4);
            terms.add(
                new TermTab(
                    Integer.parseInt(words[0]),
                    Integer.parseInt(words[1]),
                    words[2].equals("1"),
                    words.length > 3 ? words[3] : ""));
          }
          case "session-bot" -> {
            var words = rest.split(" ", 5);
            var o =
                new Bots.Override(
                    words[2].equals("1"),
                    words[4].equals("-") ? Optional.empty() : Optional.of(words[4]),
                    words[3].equals("-")
                        ? Optional.empty()
                        : Optional.of(AgentSettings.Effort.valueOf(words[3])));
            botsOf
                .computeIfAbsent(Integer.parseInt(words[0]), x -> new TreeMap<>())
                .put(words[1], o);
          }
          case "session-by" -> {
            var words = rest.split(" ", 3);
            byOf.put(Integer.parseInt(words[0]), new By(Integer.parseInt(words[1]), words[2]));
          }
          case "session-group" -> {
            var words = rest.split(" ", 3);
            var place = Integer.parseInt(words[0]);
            var what = words.length > 1 ? words[1].strip() : "";
            var value = words.length > 2 ? words[2] : "";
            switch (what) {
              case "collapsed" -> collapsedAt.add(place);
              case "apart" -> apartAt.add(place);
              case "name" -> {
                var name = unescaped(value).strip();
                if (!name.isEmpty() && name.lines().count() == 1) {
                  nameAt.put(place, name);
                }
              }
              case "hue" -> {
                for (var hue : Hue.values()) {
                  if (hue.name().equalsIgnoreCase(value.strip())) {
                    hueAt.put(place, hue);
                  }
                }
              }
              default -> { // a newer Lotuspad's
              }
            }
          }
          case "session-pin" -> {
            if (!rest.isBlank()) {
              pins.add(rest.strip());
            }
          }
          case "session-draft" -> {
            var words = rest.split(" ", 2);
            draftOf.put(Integer.parseInt(words[0]), unescaped(words.length > 1 ? words[1] : ""));
          }
          case "session-model" -> {
            var words = rest.split(" ", 5);
            var provider = AgentSettings.Provider.valueOf(words[1]);
            var effort = AgentSettings.Effort.valueOf(words[2]);
            models.put(
                Integer.parseInt(words[0]),
                new Model(
                    provider,
                    words[3].equals("-") ? "" : words[3],
                    words.length > 4 ? words[4] : "",
                    effort));
          }
          case "dock" -> {
            var words = rest.strip().split(" +");
            dockShown = Integer.parseInt(words[0]);
            for (var place : words[1].split(",")) {
              docked.add(Integer.parseInt(place));
            }
          }
          default -> { // a line a newer Lotuspad wrote
          }
        }
      }
      for (int i = 0; i < sessions.size(); i++) {
        var by = Optional.ofNullable(byOf.get(i)).filter(b -> b.parent() < sessions.size());
        sessions.set(
            i,
            new SessionTab(
                sessions.get(i).file(),
                Optional.ofNullable(models.get(i)),
                botsOf.getOrDefault(i, Map.of()),
                by,
                draftOf.getOrDefault(i, ""),
                collapsedAt.contains(i),
                apartAt.contains(i),
                Optional.ofNullable(nameAt.get(i)),
                Optional.ofNullable(hueAt.get(i))));
      }
      number = -1;
      var tree = panes.isEmpty() ? Optional.<Pane>empty() : Optional.of(tree(panes, new int[] {0}));
      return Result.ok(
          new Workspace(
              agent,
              sidebar,
              page,
              right,
              sessions,
              session,
              files,
              active,
              tree,
              terminal,
              shells,
              shell,
              git,
              docked,
              dockShown,
              otherRight,
              terms,
              terminalHeight,
              pins,
              new Searched(query, include, exclude)));
    } catch (RuntimeException e) { // a number, a path or a pane that does not read
      return Result.err(
          number < 0
              ? "the panes do not read: " + e.getMessage()
              : "line " + number + " does not read: " + e.getMessage());
    }
  }

  private static <E extends Enum<E>> E pick(E[] values, String word, E otherwise) {
    for (var v : values) {
      if (v.name().equalsIgnoreCase(word)) {
        return v;
      }
    }
    return otherwise;
  }

  private static Page pick(String word) {
    for (var p : Page.values()) {
      if (p.name().equalsIgnoreCase(word)) {
        return p;
      }
    }
    return Page.FILES;
  }

  private static FileTab file(String rest) {
    var w = rest.split(" ", 7);
    if (w.length < 7) {
      throw new IllegalArgumentException("a file's line has " + w.length + " parts");
    }
    var folds =
        w[5].equals("-")
            ? List.<Integer>of()
            : Arrays.stream(w[5].split(",")).map(Integer::valueOf).toList();
    return new FileTab(
        Path.of(w[6]),
        w[0].equals("1"),
        w[1].equals("1"),
        Integer.parseInt(w[2]),
        Integer.parseInt(w[3]),
        new Viewport(Integer.parseInt(w[4]), folds));
  }

  private static Pane tree(List<String> lines, int[] at) {
    if (at[0] >= lines.size()) {
      throw new IllegalArgumentException("a split with a side missing");
    }
    var w = lines.get(at[0]++).strip().split(" +");
    return switch (w[0]) {
      case "leaf" ->
          new Leaf(
              w[3].equals("-")
                  ? List.of()
                  : Arrays.stream(w[3].split(",")).map(Integer::valueOf).toList(),
              Integer.parseInt(w[2]),
              w[1].equals("1"));
      case "split" -> {
        var axis = Axis.valueOf(w[1]);
        float ratio = Float.parseFloat(w[2]);
        var first = tree(lines, at);
        yield new Split(axis, ratio, first, tree(lines, at));
      }
      default -> throw new IllegalArgumentException("a pane of kind " + w[0]);
    };
  }

  // ---- what is kept while Lotuspad runs
  // ----------------------------------------------------------------

  /** How long the window rests before its workspace is written. */
  static final Duration REST = Duration.ofMillis(1500);

  /** What the editor of a restored tab is asked for, once, when it first appears. */
  record Pending(TextRange range, boolean backwards, Viewport view) {}

  /**
   * What the model keeps for the workspace.
   *
   * @param views where each open file's editor was last scrolled and folded, by tab id
   * @param pending the restored tabs whose editors have not been put back yet, by tab id
   * @param seen the workspace last written or waiting to be
   * @param changes how many times the window changed from what {@code seen} was
   * @param restoring the previous workspace is being read: nothing is written over it until it has
   *     been
   * @param waiting a write is waiting for the window to rest
   * @param zooms how far each picture is zoomed, by its path ({@link Pictures}); one not here is
   *     fitted
   */
  record Live(
      Map<Integer, Viewport> views,
      Map<Integer, Pending> pending,
      Workspace seen,
      int changes,
      boolean restoring,
      boolean waiting,
      Map<String, Float> zooms) {
    Live {
      views = Map.copyOf(views);
      pending = Map.copyOf(pending);
      Objects.requireNonNull(seen, "seen");
      zooms = Map.copyOf(zooms);
    }

    static final Live NONE = new Live(Map.of(), Map.of(), EMPTY, 0, false, false, Map.of());

    Live views(Map<Integer, Viewport> v) {
      return new Live(v, pending, seen, changes, restoring, waiting, zooms);
    }

    Live pending(Map<Integer, Pending> p) {
      return new Live(views, p, seen, changes, restoring, waiting, zooms);
    }

    Live restoring(boolean on) {
      return new Live(views, pending, seen, changes, on, waiting, zooms);
    }

    Live zooms(Map<String, Float> z) {
      return new Live(views, pending, seen, changes, restoring, waiting, z);
    }

    /** Without the request for tab {@code id}'s editor: it has been put back. */
    Live done(int id) {
      if (!pending.containsKey(id)) {
        return this;
      }
      var p = new HashMap<>(pending);
      p.remove(id);
      return pending(p);
    }
  }

  sealed interface Msg extends Pad.Msg permits Viewed, Persist, Restored, Written {}

  /** The editor of tab {@code doc} was scrolled or folded. */
  record Viewed(int doc, Viewport view) implements Msg {}

  /** The window rested since change {@code changes}: write it if nothing changed since. */
  record Persist(int changes) implements Msg {}

  /**
   * What the folder's workspace held, with what its files and sessions hold now: empty when none
   * was kept.
   */
  record Restored(Path root, Result<Optional<Found>> found, boolean whole) implements Msg {
    /** The whole window, as at launch and when another folder is opened. */
    Restored(Path root, Result<Optional<Found>> found) {
      this(root, found, true);
    }
  }

  /** A write ended. */
  record Written(Result<Boolean> done) implements Msg {}

  /** A file of the workspace and what it holds now. */
  record Opened(FileTab tab, Disk.Contents contents) {}

  /**
   * A session tab of the workspace and its conversation read back; empty when it was never kept or
   * cannot be read.
   */
  record Loaded(SessionTab tab, Optional<SavedSession> saved) {}

  /** The workspace and what is on disk for it now. */
  record Found(Workspace workspace, List<Opened> files, List<Loaded> sessions, List<Path> shells) {
    Found {
      files = List.copyOf(files);
      sessions = List.copyOf(sessions);
      shells = List.copyOf(shells);
    }
  }

  static boolean background(Msg msg) {
    return true;
  }

  // ---- launch
  // ---------------------------------------------------------------------------------------------

  /**
   * Whether launching on {@code root} reads a workspace: Lotuspad keeps them and the user wants
   * them.
   */
  static boolean restores(Pad.Env env, Prefs prefs) {
    return env.workspaces() != HotExit.Backups.NONE && prefs.saving().restore();
  }

  /**
   * The model at launch, waiting for its workspace when {@code reading}; what it shows now is the
   * first to be compared with.
   */
  static Pad.Model starting(Pad.Model m, Pad.Env env, boolean reading) {
    return m.live(
        new Live(
            m.live().views(),
            m.live().pending(),
            of(m, env.sessions()),
            0,
            reading,
            false,
            m.live().zooms()));
  }

  /** At launch: the folder's workspace, read with the files, sessions and folders it names. */
  static Cmd<Pad.Msg> restore(Pad.Env env, Path root) {
    var workspaces = env.workspaces();
    var sessions = env.sessions();
    return Cmd.<Optional<Found>, Pad.Msg>perform(
        () -> read(workspaces, sessions, root), r -> new Restored(root, r));
  }

  /**
   * Reads the editor's tabs of the window kept for {@code root}, in a command, for {@link
   * #followed}.
   */
  static Cmd<Pad.Msg> restoreTabs(Pad.Env env, Path root) {
    var workspaces = env.workspaces();
    var sessions = env.sessions();
    return Cmd.<Optional<Found>, Pad.Msg>perform(
        () -> read(workspaces, sessions, root), r -> new Restored(root, r, false));
  }

  private static Optional<Found> read(HotExit.Backups store, SessionStore sessions, Path root)
      throws IOException {
    var text = store.read(root);
    if (text.isEmpty()) {
      return Optional.empty();
    }
    var decoded = decode(text.get());
    if (decoded instanceof Result.Err<Workspace> e) {
      throw new IOException(e.message());
    }
    var w = ((Result.Ok<Workspace>) decoded).value();
    var files = new ArrayList<Opened>();
    for (var f : w.files()) {
      try {
        if (belongs(root, f.path()) && Files.isRegularFile(f.path())) {
          files.add(new Opened(f, Disk.read(f.path())));
        }
      } catch (IOException | RuntimeException e) {
        // gone or unreadable since: the tab is left out
      }
    }
    var loaded = new ArrayList<Loaded>();
    for (var s : w.sessions()) {
      Optional<SavedSession> saved = Optional.empty();
      if (s.file().isPresent()) {
        try {
          saved =
              sessions.load(s.file().get()) instanceof Result.Ok<SavedSession>(var v)
                  ? Optional.of(v)
                  : Optional.empty();
        } catch (IOException | RuntimeException e) {
          saved = Optional.empty();
        }
      }
      loaded.add(new Loaded(s, saved));
    }
    var shells = w.shells().stream().filter(Files::isDirectory).toList();
    return Optional.of(new Found(w, files, loaded, shells));
  }

  // ---- putting a window back
  // -----------------------------------------------------------------------------

  /**
   * {@code m} with the window {@code f} describes put back, and the commands that follow: the
   * editor settings for each file opened, the terminals' shells started. What is already open is
   * left where it is (a file by its path, a session by its file) and what a file or a session lacks
   * is skipped. Pure.
   */
  static Next<Pad.Model, Pad.Msg> apply(Pad.Model m, Found f, Pad.Env env) {
    var w = f.workspace();
    var cmds = new ArrayList<Cmd<Pad.Msg>>();
    // the shells first: the editor's tabs may show them
    var started =
        env.terminals() != ProcessPort.NONE
            ? started(m, f, env)
            : new Started(m, Cmd.none(), Map.of());
    var model = files(started.model(), f, cmds, started.ids());
    model = sessions(model, f, env.agent().settings());
    var h =
        Harness.landed(model.harness().view(w.agent() ? Harness.View.AGENT : Harness.View.EDITOR));
    h = h.layout(h.layout().right(w.right()).otherRight(w.otherRight()));
    var own =
        Harness.settingsOf(h, env.agent()); // the shown session's model, as the composer shows it
    if (h.layout().pick(h.session().id()).isPresent()) {
      h = h.model(own.model(), own.effort());
    }
    model = Harness.ofWorkingProject(model.harness(h).sidebar(w.sidebar()));
    var side = model.projects().sidebar();
    model = model.projects(model.projects().sidebar(side.pins(new HashSet<>(w.pins()))));
    model = page(model, w.page(), w.git());
    model = searched(model, w.search());
    Cmd<Pad.Msg> all = started.cmd();
    for (var c : cmds) {
      all = all.combine(c);
    }
    var next = Next.of(model, all);
    if (!started.ids().isEmpty()) {
      next = Next.of(shown(next.state(), w, started.ids(), env), next.cmd());
    }
    var placed = next.state();
    if (!placed.panes().dock().tabs().isEmpty() && w.terminal() && !placed.terminals().open()) {
      next =
          Next.of(
              placed.terminals(placed.terminals().open(true)),
              next.cmd()); // the panel holds its files
    }
    return next;
  }

  /**
   * {@code m} with the editor's tabs {@code f} names put back: the files, their panes and the
   * bottom panel's. Pure.
   */
  static Next<Pad.Model, Pad.Msg> tabs(Pad.Model m, Found f) {
    var cmds = new ArrayList<Cmd<Pad.Msg>>();
    var model = files(m, f, cmds, Map.of());
    Cmd<Pad.Msg> all = Cmd.none();
    for (var c : cmds) {
      all = all.combine(c);
    }
    return Next.of(model, all);
  }

  /**
   * Whether tab {@code t} belongs to the folder it was opened in: all but terminals and text with
   * no file.
   */
  static boolean ofFolder(Pad.Tab t) {
    return switch (t) {
      case Pad.Term _ -> false;
      case Pad.Doc d -> d.path().isPresent();
      default -> true;
    };
  }

  /**
   * {@code m} leaving its folder: the editor's tabs that belong to it ({@link #ofFolder}) close, as
   * they are kept in its workspace, written by the caller; a tab with unsaved changes stays open.
   * Nothing closes while the window of the folder is still being read, since it is not written
   * then.
   */
  static Pad.Model left(Pad.Model m) {
    if (m.live().restoring()) {
      return m;
    }
    return Menus.closeWhere(m, i -> ofFolder(m.docs().get(i)));
  }

  /**
   * {@code m} following a session into its working folder {@code root}: the window of the folder it
   * leaves is written and its tabs close ({@link #left}), and the editor's tabs kept for {@code
   * root} come back; the session tabs, the panels and what the main area shows stay as they are.
   */
  static Next<Pad.Model, Pad.Msg> followed(Pad.Model m, Path root, Pad.Env env) {
    if (root.equals(m.root())) {
      return Next.of(m);
    }
    var write = keeping(m, env);
    boolean reading = restores(env, m.prefs());
    var model = (reading ? left(m) : m).rooted(root).live(m.live().restoring(reading));
    return Next.of(model, reading ? write.combine(restoreTabs(env, root)) : write);
  }

  /** The page of the sidebar the model shows. */
  static Page page(Pad.Model m) {
    return m.projects().panel().shown()
        ? Page.GIT
        : ProjectSearch.state(m).shown()
            ? Page.SEARCH
            : Outline.state(m).shown() ? Page.OUTLINE : Page.FILES;
  }

  private static Pad.Model page(Pad.Model m, Page page, GitLook look) {
    var git =
        m.projects()
            .panel()
            .shown(page == Page.GIT)
            .listing(look.listing())
            .grouping(look.grouping());
    var search = ProjectSearch.state(m).shown(page == Page.SEARCH);
    var outline = Outline.state(m).shown(page == Page.OUTLINE);
    return Outline.with(ProjectSearch.with(m.projects(m.projects().panel(git)), search), outline);
  }

  /**
   * {@code m} with the Search page asked what {@code asked} says: the query and the filters in its
   * fields, nothing found until it runs.
   */
  private static Pad.Model searched(Pad.Model m, Searched asked) {
    var s = ProjectSearch.state(m);
    if (searched(s).equals(asked)) {
      return m;
    }
    return ProjectSearch.with(m, s.kept(asked.query(), asked.include(), asked.exclude()));
  }

  /**
   * {@code m} with the editor's tabs of {@code f} put back, in their order, then what was open that
   * it does not name: its files, the terminals' tabs whose shells started ({@code terminals}: a
   * place in the workspace's shells to the terminal's id), their panes and the bottom panel's.
   */
  private static Pad.Model files(
      Pad.Model m, Found f, List<Cmd<Pad.Msg>> cmds, Map<Integer, Integer> terminals) {
    var w = f.workspace();
    var have = new HashMap<Path, Pad.Tab>();
    for (var t : m.docs()) {
      t.path().ifPresent(p -> have.put(p, t));
    }
    var tabs = new ArrayList<Pad.Tab>();
    var ids = new HashMap<Integer, Integer>(); // a place in the workspace's files -> the tab's id
    var views = new HashMap<>(m.live().views());
    var pending = new HashMap<>(m.live().pending());
    int next = m.nextId();
    var named = new HashSet<Path>();
    var open = new LinkedHashMap<Integer, Pad.Tab>();
    for (var o : f.files()) {
      var tab = o.tab();
      int place = w.files().indexOf(tab);
      var existing = have.get(tab.path());
      Pad.Tab t;
      if (existing != null) { // a file that was open already (kept unsaved at quit) stays as it is
        t = existing;
      } else {
        t = Pad.tab(next++, tab.path(), o.contents(), tab.preview(), m.prefs().indent());
        if (t instanceof Pad.Doc d) {
          var text = d.text();
          var caret = at(text, tab.anchor(), tab.caret());
          t = d.caret(caret);
          cmds.add(Saves.configure(t.id(), tab.path()));
        }
        if (tab.pinned()) {
          t = t.pinned(true);
        }
      }
      views.put(t.id(), tab.view());
      if (existing == null && t instanceof Pad.Doc d) {
        int length = d.text().length();
        var range = tab.range();
        pending.put(
            t.id(),
            new Pending(
                new TextRange(Math.min(range.start(), length), Math.min(range.end(), length)),
                tab.caret() < tab.anchor(),
                tab.view()));
      }
      if (named.add(tab.path())) {
        ids.put(place, t.id());
        open.put(t.id(), t);
      }
    }
    var order = new ArrayList<>(open.values());
    var inEditor = new HashSet<Integer>();
    for (var t : m.docs()) {
      if (t instanceof Pad.Term term) {
        inEditor.add(term.terminal());
      }
    }
    for (int k = 0;
        k < w.terms().size();
        k++) { // at its place among the tabs kept, the files' order kept
      var term = w.terms().get(k);
      var terminal = terminals.get(term.shell());
      if (terminal == null || !inEditor.add(terminal)) {
        continue;
      }
      var t = new Pad.Term(next++, terminal, term.name(), false, term.pinned());
      ids.put(w.files().size() + k, t.id());
      order.add(Math.min(term.at(), order.size()), t);
    }
    for (var t : m.docs()) {
      if (!open.containsKey(t.id())) {
        order.add(t);
      }
    }
    int shown = -1;
    var wanted = w.active() >= 0 ? ids.get(w.active()) : null;
    for (int i = 0; i < order.size(); i++) {
      if (wanted != null && order.get(i).id() == wanted) {
        shown = i;
      }
    }
    if (shown < 0) {
      shown = order.isEmpty() ? -1 : Math.min(Math.max(m.active(), 0), order.size() - 1);
    }
    var live = m.live().views(views).pending(pending);
    var model = m.docs(order, shown).nextId(next).live(live);
    var placed = w.panes().isPresent() ? model.panes(panes(w.panes().get(), ids, model)) : model;
    var docked = w.docked().stream().map(ids::get).filter(Objects::nonNull).toList();
    if (docked.isEmpty()) {
      return placed;
    }
    var dockShown = ids.get(w.dockShown());
    var panes = placed.panes();
    for (int doc : docked) {
      panes = panes.toDock(doc);
    }
    // the panel shows what it showed; the editor area keeps its own tab active
    var kept = placed.panes(panes.dock(new Panes.Dock(docked, dockShown == null ? -1 : dockShown)));
    boolean working =
        dockShown != null && w.active() == w.dockShown(); // the panel's file had the keyboard
    int index =
        kept.docs().stream()
            .map(Pad.Tab::id)
            .toList()
            .indexOf(working ? dockShown : kept.panes().focusedLeaf().shown());
    return index >= 0 ? kept.docs(kept.docs(), index) : kept;
  }

  private static Panes panes(Pane tree, Map<Integer, Integer> ids, Pad.Model m) {
    var counter = new int[] {0};
    int[] focus = {-1};
    var root = build(tree, ids, counter, focus);
    if (root.isEmpty()) {
      return m.panes();
    }
    return new Panes(
        root.get(), focus[0] >= 0 ? focus[0] : new Panes(root.get(), 0).leaves().getFirst().id());
  }

  private static Optional<Panes.Pane> build(
      Pane p, Map<Integer, Integer> ids, int[] counter, int[] focus) {
    return switch (p) {
      case Leaf l -> {
        var tabs = l.tabs().stream().map(ids::get).filter(Objects::nonNull).toList();
        if (tabs.isEmpty()) {
          yield Optional.empty();
        }
        int id = counter[0]++;
        if (l.focused()) {
          focus[0] = id;
        }
        var shown = ids.get(l.shown());
        yield Optional.of(
            new Panes.Leaf(
                id, tabs, shown != null && tabs.contains(shown) ? shown : tabs.getFirst()));
      }
      case Split s -> {
        int id = counter[0]++;
        var a = build(s.first(), ids, counter, focus);
        var b = build(s.second(), ids, counter, focus);
        yield a.isPresent() && b.isPresent()
            ? Optional.of(new Panes.Split(id, s.axis(), s.ratio(), a.get(), b.get()))
            : a.isPresent() ? a : b;
      }
    };
  }

  /** A selection of a text from {@code anchor} to {@code caret}, both held inside it. */
  static Position at(Rope text, int anchor, int caret) {
    int length = text.length();
    var end = HotExit.at(text, Math.min(caret, length));
    int from = Math.min(anchor, length);
    return new Position(end.line(), end.column(), end.index(), Math.abs(end.index() - from), from);
  }

  /**
   * The sessions: those of the workspace that are not open already, in their order, the shown one
   * shown. A tab nothing was asked in takes an open session nothing was asked in before a new one
   * is made, so bringing a workspace back over a window that shows it adds no tab; of its tabs
   * nothing was asked in, one comes back, since more hold nothing. Each comes back on its own model
   * ({@code now}'s keys).
   */
  private static Pad.Model sessions(Pad.Model m, Found f, AgentSettings now) {
    var w = f.workspace();
    if (f.sessions().isEmpty()) {
      return m;
    }
    var h = m.harness();
    var first = h.sessions().getFirst();
    boolean untouched =
        h.sessions().size() == 1
            && first.items().isEmpty()
            && h.draft().isEmpty()
            && !first.busy()
            && !h.layout().pinned().contains(first.id())
            && h.library().files().isEmpty();
    var open = new HashSet<>(h.library().files().values());
    var blank = new ArrayDeque<String>(); // open sessions nothing was asked in, each taken once
    for (var s : h.sessions()) {
      if (s.items().isEmpty()
          && !s.busy()
          && (!h.layout().pinned().contains(s.id()) || Harness.belongs(m, s.id()))) {
        blank.add(s.id());
      }
    }
    var taken = new HashSet<String>();
    var target = "";
    int place = 0;
    var ids = new ArrayList<String>(); // each tab's session, by its place in the workspace
    var foreign = foreign(m, f.sessions());
    for (var l : f.sessions()) {
      String id;
      if (foreign.contains(place)) {
        id = ""; // another project's, written before each folder kept only its own: left out
      } else if (l.saved().isPresent() && !open.contains(l.tab().file().get())) {
        h = h.reopen(l.saved().get(), l.tab().file().get());
        id = h.session().id();
      } else if (l.saved().isPresent()) {
        id =
            h.library().files().entrySet().stream()
                .filter(e -> e.getValue().equals(l.tab().file().get()))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse("");
      } else if (l.tab().file().isEmpty() && !taken.isEmpty() && l.tab().draft().isEmpty()) {
        id = taken.iterator().next(); // one blank tab is enough: more hold nothing
      } else if (l.tab().file().isEmpty() && free(blank, h, l.tab().draft()).isPresent()) {
        id = free(blank, h, l.tab().draft()).get();
        blank.remove(id);
        taken.add(id);
      } else if (l.tab().file().isEmpty()) {
        h = h.fresh(m.prefs().defaultMode());
        id = h.session().id();
        taken.add(id);
      } else {
        id = ""; // its file cannot be read: left out
      }
      if (place == w.session() && !id.isEmpty()) {
        target = id;
      }
      if (!id.isEmpty() && !l.tab().draft().isEmpty()) {
        h = h.draft(id, l.tab().draft());
      }
      if (!id.isEmpty() && l.tab().model().isPresent()) {
        h = h.layout(h.layout().pick(id, l.tab().model().get().settings(now)));
      }
      if (!id.isEmpty() && !l.tab().bots().isEmpty()) {
        h = h.layout(h.layout().bots(h.layout().bots().overrides(id, l.tab().bots())));
      }
      ids.add(id);
      place++;
    }
    for (int i = 0; i < ids.size(); i++) { // who started each session a bot runs
      var by = f.sessions().get(i).tab().by();
      if (by.isPresent() && !ids.get(i).isEmpty() && !ids.get(by.get().parent()).isEmpty()) {
        h =
            h.layout(
                h.layout()
                    .bots(
                        h.layout()
                            .bots()
                            .spawned(
                                ids.get(i),
                                new Bots.Spawned(ids.get(by.get().parent()), by.get().bot()))));
      }
    }
    var collapsed = new HashSet<String>();
    var apart = new HashSet<String>();
    var names = new HashMap<String, String>();
    var hues = new HashMap<String, Hue>();
    for (int i = 0; i < ids.size(); i++) {
      var tab = f.sessions().get(i).tab();
      var id = ids.get(i);
      if (!id.isEmpty()) {
        tab.name().ifPresent(n -> names.put(id, n));
        tab.hue().ifPresent(c -> hues.put(id, c));
      }
      if (!ids.get(i).isEmpty() && tab.collapsed()) {
        collapsed.add(ids.get(i));
      }
      if (!ids.get(i).isEmpty() && tab.apart()) {
        apart.add(ids.get(i));
      }
    }
    h = h.layout(h.layout().groups(new TabGroups.State(collapsed, apart, names, hues)));
    if (untouched && !taken.contains(first.id())) {
      h = h.without(0, m.prefs().defaultMode());
    }
    var order = new ArrayList<String>();
    for (var id : ids.stream().filter(x -> !x.isEmpty()).distinct().toList()) {
      if (h.layout().tabs().contains(id)) {
        order.add(id);
      }
    }
    for (var id : h.layout().tabs()) {
      if (!order.contains(id)) {
        order.add(id);
      }
    }
    h = h.layout(h.layout().arranged(order));
    if (target.isEmpty() && w.session() >= 0) { // the shown one is gone: the last that came back
      target =
          ids.reversed().stream()
              .filter(x -> !x.isEmpty())
              .findFirst()
              .orElse(h.sessions().getLast().id());
    }
    for (int i = 0; i < h.sessions().size(); i++) {
      if (h.sessions().get(i).id().equals(target)) {
        h = h.current(i);
      }
    }
    return m.harness(h);
  }

  /**
   * The places in {@code loaded} of the sessions of another project on {@code m}'s list, and of
   * those such a session started: a session started by another shows with its starter, wherever it
   * works ({@link Harness#projectTabs}). A session whose folder is no project known yet (a worktree
   * not listed so far) is kept.
   */
  private static Set<Integer> foreign(Pad.Model m, List<Loaded> loaded) {
    var project = Harness.workingProject(m);
    var out = new HashSet<Integer>();
    for (int i = 0; i < loaded.size(); i++) {
      int at = i;
      for (int step = 0; step < loaded.size(); step++) { // up to the first starter, past no cycle
        var by = loaded.get(at).tab().by();
        if (by.isEmpty() || by.get().parent() == at || by.get().parent() >= loaded.size()) {
          break;
        }
        at = by.get().parent();
      }
      var owner =
          loaded.get(at).saved().flatMap(s -> folder(s.root())).flatMap(m.projects()::owner);
      if (owner.isPresent() && !owner.get().equals(project)) {
        out.add(i);
      }
    }
    return out;
  }

  private static Optional<Path> folder(String root) {
    try {
      return Optional.of(Path.of(root).toAbsolutePath().normalize());
    } catch (InvalidPathException e) {
      return Optional.empty();
    }
  }

  /**
   * The first of the open sessions nothing was asked in, {@code blank}, a tab bringing back {@code
   * draft} can take: any, when it brings none; else one with nothing written, so no draft is
   * written over.
   */
  private static Optional<String> free(Deque<String> blank, Harness.State h, String draft) {
    return blank.stream()
        .filter(id -> draft.isEmpty() || h.drafts().getOrDefault(id, "").isEmpty())
        .findFirst();
  }

  /**
   * The shells started ({@code ids}: a place in the workspace's shells to the terminal's id) and
   * their commands.
   */
  private record Started(Pad.Model model, Cmd<Pad.Msg> cmd, Map<Integer, Integer> ids) {}

  /**
   * The shells of the workspace started in their folders, those whose folder is still there; none
   * when the user opened a terminal already.
   */
  private static Started started(Pad.Model m, Found f, Pad.Env env) {
    var w = f.workspace();
    if (!m.terminals().tabs().isEmpty()) {
      return new Started(m, Cmd.none(), Map.of());
    }
    var state = m;
    Cmd<Pad.Msg> cmd = Cmd.none();
    var ids = new HashMap<Integer, Integer>();
    int found = 0; // f.shells() is w.shells() without the folders gone, in order
    for (int i = 0; i < w.shells().size() && found < f.shells().size(); i++) {
      if (!f.shells().get(found).equals(w.shells().get(i))) {
        continue;
      }
      found++;
      var started =
          Terminals.update(state, new Terminals.NewShell(Optional.of(w.shells().get(i))), env);
      state = started.state();
      cmd = cmd.combine(started.cmd());
      ids.put(i, state.terminals().active());
    }
    return new Started(state, cmd, Map.copyOf(ids));
  }

  /**
   * {@code m} with the shown shell shown, when it is the panel's, and the panel open or closed as
   * it was; the panel shows the file it showed, and the tab that had the keyboard keeps it.
   */
  private static Pad.Model shown(Pad.Model m, Workspace w, Map<Integer, Integer> ids, Pad.Env env) {
    var terminal = w.shell() >= 0 ? ids.get(w.shell()) : null;
    var picked =
        terminal != null && w.dockShown() < 0 && !Terminals.inEditor(m).contains(terminal)
            ? Terminals.update(m, new Terminals.Pick(terminal), env).state()
            : m;
    var kept = picked.panes(picked.panes().dock(m.panes().dock())).docs(picked.docs(), m.active());
    var t = kept.terminals().open(w.terminal() && !Terminals.inPanel(kept).isEmpty());
    return kept.terminals(w.terminalHeight() > 0 ? t.height(w.terminalHeight()) : t);
  }

  // ---- keeping it
  // ----------------------------------------------------------------------------------------

  /**
   * {@code next} with the window's workspace written once it has rested for {@link #REST}: a change
   * from what was last written starts the wait, a change within it lets it begin again. Moving the
   * pointer changes nothing and writes nothing. While the previous workspace is still being read
   * nothing is written, so what it held is not lost.
   */
  static Next<Pad.Model, Pad.Msg> follow(Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    var m = next.state();
    if (env.workspaces() == HotExit.Backups.NONE || m.live().restoring() || m.welcome()) {
      return next;
    }
    var now = of(m, env.sessions());
    var live = m.live();
    if (now.equals(live.seen())) {
      return next;
    }
    var changed =
        new Live(live.views(), live.pending(), now, live.changes() + 1, false, true, live.zooms());
    if (live.waiting()) {
      return Next.of(m.live(changed), next.cmd());
    }
    return Next.of(
        m.live(changed), next.cmd().combine(Cmd.after(REST, new Persist(changed.changes()))));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var live = m.live();
    return switch (msg) {
      case Viewed(var doc, var view) ->
          Next.of(m.live(live.views(with(live.views(), doc, view)).done(doc)));
      case Persist(var changes) -> {
        if (!live.waiting() || env.workspaces() == HotExit.Backups.NONE) {
          yield Next.of(m);
        }
        if (changes != live.changes()) { // it changed while waiting: wait for it to rest again
          yield Next.of(m, Cmd.after(REST, new Persist(live.changes())));
        }
        var text = encode(live.seen());
        var store = env.workspaces();
        var root = m.root();
        yield Next.of(
            m.live(
                new Live(
                    live.views(),
                    live.pending(),
                    live.seen(),
                    live.changes(),
                    false,
                    false,
                    live.zooms())),
            Cmd.perform(
                () -> {
                  store.write(root, text);
                  return true;
                },
                Written::new));
      }
      case Written _ -> Next.of(m);
      case Restored(var root, var _, var _) when !root.equals(m.root()) || !live.restoring() ->
          Next.of(m);
      case Restored(var _, var found, var whole) ->
          found.fold(
              f -> {
                var done = m.live(live.restoring(false));
                if (f.isEmpty()) {
                  return Next.<Pad.Model, Pad.Msg>of(
                      done, whole ? Terminals.startOpen(done, env) : Cmd.none());
                }
                var applied = whole ? apply(done, f.get(), env) : tabs(done, f.get());
                var model = applied.state();
                return Next.of(
                    model.live(
                        new Live(
                            model.live().views(),
                            model.live().pending(),
                            of(model, env.sessions()),
                            model.live().changes(),
                            false,
                            false,
                            model.live().zooms())),
                    applied.cmd());
              },
              err ->
                  Toasts.show(
                      m.live(live.restoring(false)),
                      Kit.Tone.ERROR,
                      "Could not bring back the last session",
                      err));
    };
  }

  private static Map<Integer, Viewport> with(Map<Integer, Viewport> views, int doc, Viewport v) {
    var out = new HashMap<>(views);
    out.put(doc, v);
    return out;
  }

  /**
   * Writes the window's workspace now, as the app closes. Blocks; call it off the UI thread.
   * Nothing is written while the previous one is still being read, or when workspaces are not kept
   * here.
   */
  static void keep(Pad.Model m, Pad.Env env) {
    if (env.workspaces() == HotExit.Backups.NONE || m.live().restoring() || m.welcome()) {
      return;
    }
    try {
      env.workspaces().write(m.root(), encode(of(m, env.sessions())));
    } catch (IOException e) {
      System.err.println("lotuspad: could not keep the window: " + e.getMessage());
    }
  }

  /**
   * {@code m} on another folder {@code root} ({@code Open Folder}): the window of the folder it
   * leaves is written now and its editor tabs close ({@link #left}), and the folder's own window is
   * read, as at launch, and put back over what is open: a tab with unsaved changes stays, and a
   * file or a session already open is not opened twice.
   */
  static Next<Pad.Model, Pad.Msg> switched(Pad.Model m, Path root, Pad.Env env) {
    if (root.equals(m.root())) {
      return Next.of(m);
    }
    var write = keeping(m, env);
    boolean reading = restores(env, m.prefs());
    var model = (reading ? left(m) : m).rooted(root).live(m.live().restoring(reading));
    return Next.of(model, reading ? write.combine(restore(env, root)) : write);
  }

  /** The model's workspace written now, in a command, before another folder replaces it. */
  static Cmd<Pad.Msg> keeping(Pad.Model m, Pad.Env env) {
    if (env.workspaces() == HotExit.Backups.NONE || m.live().restoring() || m.welcome()) {
      return Cmd.none();
    }
    var text = encode(of(m, env.sessions()));
    var store = env.workspaces();
    var root = m.root();
    return Cmd.perform(
        () -> {
          store.write(root, text);
          return true;
        },
        Written::new);
  }
}
