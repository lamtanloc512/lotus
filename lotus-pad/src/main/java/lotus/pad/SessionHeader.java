package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Axis;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.pad.diff.Diffs;
import lotus.pad.text.Memo;

/**
 * The Agent view's header over the conversation (ADR 0124): a breadcrumb of the session and the
 * sub-agent shown in its place, with a switcher among its sub-agents; the session's mode; on the
 * right the Environment popover and a "…" menu; under it the tabs Chat, Trajectory and Statistics.
 * Each session keeps its tab and the sub-agent it shows ({@link State}, in {@link Chat#header}).
 *
 * <p>Also the Agent view's ways between sessions without tabs: ⌃Tab and ⌃⇧Tab to the next and
 * previous in the sidebar's order ({@link #order}), ⌘1 to ⌘9 to the first nine there. Pure views
 * and a pure update.
 */
final class SessionHeader {

  private SessionHeader() {}

  /** The three ways to read a session. */
  enum Tab {
    CHAT("Chat"),
    TRAJECTORY("Trajectory"),
    STATISTICS("Statistics");

    final String label;

    Tab(String label) {
      this.label = label;
    }
  }

  /** The header's popovers, opened as a {@link Menus.Header} menu. */
  enum Pop {
    /** The sub-agents of the session, a row each that shows it. */
    SWITCHER,
    /** The project, branch, local changes and sub-agents at work. */
    ENVIRONMENT,
    /** Rename, Copy Session ID, Delete. */
    MORE
  }

  /**
   * What one session shows under the header. Value type.
   *
   * @param tab the tab shown
   * @param agent the sub-agent shown in the session's place, by id; empty for the session itself
   * @param visited the tabs opened since the session was made, the shown one among them: they stay
   *     laid out under the shown one, so each keeps its scroll
   */
  record Reading(Tab tab, Optional<String> agent, Set<Tab> visited) {

    /** A session as it starts: its own conversation, in Chat. */
    static final Reading START = new Reading(Tab.CHAT, Optional.empty(), Set.of(Tab.CHAT));

    Reading {
      Objects.requireNonNull(tab, "tab");
      Objects.requireNonNull(agent, "agent");
      var all = EnumSet.of(tab);
      all.addAll(visited);
      visited = Set.copyOf(all);
    }

    /** This showing {@code t}. */
    Reading tab(Tab t) {
      return new Reading(t, agent, visited);
    }

    /** This showing sub-agent {@code a}, or the session itself when empty. */
    Reading agent(Optional<String> a) {
      return new Reading(tab, a, visited);
    }
  }

  /**
   * What each session shows under the header, by session id; a session that shows what it started
   * with has no entry. Value type.
   *
   * <p>Laws: {@code with(id, r).of(id)} is {@code r}; {@code with(a, r).of(b)} is {@code of(b)} for
   * {@code a ≠ b}; {@code with(id, of(id))} equals this; {@code forgotten(id).of(id)} is {@link
   * Reading#START}.
   */
  record State(Map<String, Reading> sessions) {

    /** No session has left its start. */
    static final State EMPTY = new State(Map.of());

    State {
      sessions = Map.copyOf(sessions);
    }

    /** What session {@code id} shows. */
    Reading of(String id) {
      return sessions.getOrDefault(id, Reading.START);
    }

    /** This with session {@code id} showing {@code r}. */
    State with(String id, Reading r) {
      if (r.equals(of(id))) {
        return this;
      }
      var map = new HashMap<>(sessions);
      if (r.equals(Reading.START)) {
        map.remove(id);
      } else {
        map.put(id, r);
      }
      return new State(map);
    }

    /** This without session {@code id}: the session is gone. */
    State forgotten(String id) {
      if (!sessions.containsKey(id)) {
        return this;
      }
      var map = new HashMap<>(sessions);
      map.remove(id);
      return new State(map);
    }
  }

  /** Messages of the header. */
  sealed interface Msg extends Pad.Msg permits ShowTab, ShowAgent, ShowRoot, Cycle, OpenShown {}

  /** Session {@code session} shows tab {@code tab}. */
  record ShowTab(String session, Tab tab) implements Msg {}

  /** Session {@code session} shows its sub-agent {@code agent} in its place, in Chat. */
  record ShowAgent(String session, String agent) implements Msg {}

  /** Session {@code session} shows its own conversation again. */
  record ShowRoot(String session) implements Msg {}

  /** The session {@code by} rows on in the sidebar's order (⌃Tab 1, ⌃⇧Tab -1), round the end. */
  record Cycle(int by) implements Msg {}

  /** The session in row {@code index} of the sidebar's order (⌘1 is 0). */
  record OpenShown(int index) implements Msg {}

  /** What session {@code id} shows under the header in {@code m}. */
  static Reading reading(Pad.Model m, String id) {
    return m.harness().layout().chat().header().of(id);
  }

  /** The sub-agent session {@code s} shows in its place, if it still has it. */
  static Optional<Session.SubAgent> shown(Pad.Model m, Session s) {
    return reading(m, s.id()).agent().flatMap(id -> agent(s, id));
  }

  private record AgentKey(HarnessView.Same items, String agent) {}

  /** What a session's items hold, worked out once per change of them: never per frame. */
  private static final Memo<AgentKey, Optional<Session.SubAgent>> AGENTS =
      new Memo<>(64, 64, x -> 1);

  private static final Memo<HarnessView.Same, Boolean> STARTED = new Memo<>(64, 64, x -> 1);

  /** Sub-agent {@code id} of {@code s}, at any depth. */
  private static Optional<Session.SubAgent> agent(Session s, String id) {
    return AGENTS.get(new AgentKey(new HarnessView.Same(s.items()), id), x -> s.agent(id));
  }

  /** Whether {@code s} started any sub-agent. */
  private static boolean started(Session s) {
    return STARTED.get(new HarnessView.Same(s.items()), x -> !s.agents().isEmpty());
  }

  /**
   * The sessions the sidebar lists, in its order: each project's in turn, as many as it shows
   * ({@link ProjectSessions#rows}).
   */
  static List<ProjectSessions.Entry> order(Pad.Model m) {
    var out = new ArrayList<ProjectSessions.Entry>();
    var chat = m.harness().layout().chat();
    for (var root : m.projects().roots()) {
      var all = ProjectSessions.of(m, root);
      int n = ProjectSessions.shown(all.size(), chat.open(Chat.sessions(root), false));
      out.addAll(all.subList(0, n));
    }
    return out;
  }

  /**
   * Where {@code by} rows on from the shown session's row lands among {@code rows} rows, round the
   * end; from the first row going on and the last going back when the shown session has none
   * ({@code at} negative). Pure.
   */
  static int step(int at, int by, int rows) {
    if (at < 0) {
      return by > 0 ? 0 : rows - 1;
    }
    return Math.floorMod(at + by, rows);
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var h = m.harness();
    return switch (msg) {
      case ShowTab(var id, var tab) -> Next.of(with(m, id, reading(m, id).tab(tab)));
      case ShowAgent(var id, var agent) ->
          Next.of(
              h.byId(id)
                  .flatMap(s -> s.agent(agent))
                  .map(a -> with(m, id, reading(m, id).agent(Optional.of(agent)).tab(Tab.CHAT)))
                  .orElse(m));
      case ShowRoot(var id) -> Next.of(with(m, id, reading(m, id).agent(Optional.empty())));
      case Cycle(var by) -> {
        var rows = order(m);
        if (rows.isEmpty()) {
          yield Next.of(m);
        }
        var current = h.session().id();
        int at = -1;
        for (int i = 0; i < rows.size(); i++) {
          if (rows.get(i).live() >= 0 && rows.get(i).key().equals(current)) {
            at = i;
            break;
          }
        }
        yield Pad.update(m, rows.get(step(at, by, rows.size())).open(), env);
      }
      case OpenShown(var index) -> {
        var rows = order(m);
        yield index < 0 || index >= rows.size()
            ? Next.of(m)
            : Pad.update(m, rows.get(index).open(), env);
      }
    };
  }

  private static Pad.Model with(Pad.Model m, String id, Reading r) {
    var h = m.harness();
    var chat = h.layout().chat();
    return m.harness(h.layout(h.layout().chat(chat.header(chat.header().with(id, r)))));
  }

  // ---- the header -------------------------------------------------------------------------------

  /** The header's first row's height and the tab row's, in spacing units. */
  private static final float BAR = 11, TABS = 9;

  /**
   * The header: the breadcrumb, the mode, {@code tools} (the context ring and the add button, where
   * they were), Environment and "…", over the tab row.
   */
  static Node<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k, List<Node<Pad.Msg>> tools) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var s = m.harness().session();
    var r = reading(m, s.id());
    var agent = r.agent().flatMap(id -> agent(s, id));
    var parts = new ArrayList<Node<Pad.Msg>>();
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
              .onPress(new ShowRoot(s.id()))
              .tooltip("Back to the session")
              .giveUp(2)
              .clip());
      parts.add(k.text("/", Type.SM).color(t.border()));
      parts.add(
          k.text(title(agent.get()), Type.SM)
              .color(look.ink())
              .fontWeight(FontWeight.MEDIUM)
              .maxLines(1)
              .giveUp(1));
    }
    if (started(s)) {
      parts.add(
          k.iconMenuButton(
              Icons.CHEVRONS_UP_DOWN,
              a -> new Menus.ShowMenu(new Menus.Header(Pop.SWITCHER), a),
              Kit.Size.XS,
              "Subagents"));
    }
    parts.add(
        k.item(
                Kit.Size.XS,
                false,
                List.of(
                    k.icon(HarnessView.modeIcon(s.mode()), 13).color(look.muted()),
                    k.text(HarnessView.modeName(s.mode()), Type.XS).color(look.muted()).noWrap()))
            .onPressAt(a -> new Menus.ShowMenu(new Menus.ModePick(), a))
            .tooltip("Mode"));
    parts.add(ui.spacer());
    parts.addAll(tools);
    parts.add(
        k.iconMenuButton(
            Icons.LIST,
            a -> new Menus.ShowMenu(new Menus.Header(Pop.ENVIRONMENT), a),
            Kit.Size.SM,
            "Environment"));
    parts.add(
        k.iconMenuButton(
            Icons.ELLIPSIS,
            a -> new Menus.ShowMenu(new Menus.Header(Pop.MORE), a),
            Kit.Size.SM,
            "More"));
    var bar =
        new Node.Box<>(Axis.ROW, List.copyOf(parts), Style.empty(), List.of())
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(BAR))
            .padding(Insets.symmetric(0, t.space(4)));
    return ui.column(bar, tabs(s.id(), r.tab(), k), ui.row().height(1).background(look.hairline()));
  }

  /** The tab row: a label each, the shown one in the ink with the accent's line under it. */
  private static Node<Pad.Msg> tabs(String session, Tab shown, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var row = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var tab : Tab.values()) {
      boolean on = tab == shown;
      var label =
          k.text(tab.label, Type.SM)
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
              .onPress(new ShowTab(session, tab))
              .access(Access.of(Role.TAB).label(tab.label).selected(on))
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
  static Node<Pad.Msg> body(Pad.Model m, Session s, Node<Pad.Msg> chat, Kit<Pad.Msg> k) {
    var r = reading(m, s.id());
    var panes = new ArrayList<Node.Keyed<Pad.Msg>>(Tab.values().length);
    panes.add(pane(m, r.tab(), chat, k).key(r.tab().name()));
    for (var tab : Tab.values()) {
      if (tab != r.tab() && r.visited().contains(tab)) {
        panes.add(
            pane(m, tab, chat, k)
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

  private static Node.Box<Pad.Msg> pane(Pad.Model m, Tab tab, Node<Pad.Msg> chat, Kit<Pad.Msg> k) {
    var content =
        switch (tab) {
          case CHAT -> chat;
          case TRAJECTORY -> TrajectoryView.view(m, k);
          case STATISTICS -> StatisticsView.view(m, k);
        };
    return k.ui().column(content).grow(1);
  }

  /** A sub-agent's title: the first line of its task, else what it is called. */
  static String title(Session.SubAgent a) {
    var task = SubAgentsView.firstLine(a.task());
    return task.isEmpty() ? a.label() : task;
  }

  /**
   * What a sub-agent used, in tokens: its context after its last call and what it wrote; empty
   * before it reported any.
   */
  static String tokens(Session.SubAgent a) {
    var u = a.session().usage();
    int n = u.context() + u.output();
    return n == 0 ? "" : HarnessView.tokens(n) + " tok";
  }

  /** Whether sub-agent {@code a} is still at work: running, waiting on its parent, or behind. */
  static boolean working(Session.SubAgent a) {
    return switch (a.state()) {
      case RUNNING, WAITING, BACKGROUND -> true;
      case DONE, FAILED, STOPPED -> false;
    };
  }

  // ---- the popovers -----------------------------------------------------------------------------

  /** The popover {@code pop} at {@code at}. */
  static Node<Pad.Msg> layer(Pad.Model m, Anchor at, Pop pop, Kit<Pad.Msg> k) {
    return switch (pop) {
      case SWITCHER -> switcher(m, at, k);
      case ENVIRONMENT -> environment(m, at, k);
      case MORE -> k.contextMenu(at, new Menus.CloseMenu(), more(m), Kit.MENU_WIDTH);
    };
  }

  /** The switcher's width and a row's height. */
  private static final float SWITCHER_WIDTH = 440, AGENT_ROW = 52;

  private static Node<Pad.Msg> switcher(Pad.Model m, Anchor at, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var s = m.harness().session();
    var shown = reading(m, s.id()).agent();
    var all = SubAgentsView.all(s);
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>(all.size());
    for (var placed : all) {
      var a = placed.agent();
      var numbers = new ArrayList<Node.Keyed<Pad.Msg>>(2);
      var spent = tokens(a);
      if (!spent.isEmpty()) {
        numbers.add(k.text(spent, Type.XS).color(look.muted()).noWrap().key("tokens"));
      }
      if (a.seconds() > 0) {
        numbers.add(
            k.text(HarnessView.clock(a.seconds()), Type.XS)
                .color(look.muted())
                .noWrap()
                .key("time"));
      }
      boolean on = shown.filter(a.id()::equals).isPresent();
      rows.add(
          ui.row(
                  ui.row().width(t.space(4) * placed.depth()),
                  SubAgentsView.mark(a, k, true),
                  ui.column(
                          k.text(title(a), Type.SM).color(look.ink()).maxLines(1),
                          k.text(a.label(), Type.XS).color(look.muted()).maxLines(1))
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
              .onPress(new ShowAgent(s.id(), a.id()))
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

  private static Node<Pad.Msg> environment(Pad.Model m, Anchor at, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var h = m.harness();
    var s = h.session();
    var root = h.layout().root(s.id(), m.root());
    var project = m.projects().owner(root).orElse(root);
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    float height = 0;
    rows.add(head(k, "Environment", "").key("head"));
    height += ENV_HEAD;
    rows.add(
        line(
                k,
                Icons.FOLDER,
                List.of(
                    k.text(name(project), Type.SM).color(look.ink()).maxLines(1).giveUp(1),
                    k.text("· " + where(project.getParent()), Type.SM)
                        .color(look.muted())
                        .maxLines(1)
                        .giveUp(2)))
            .key("project"));
    height += ENV_ROW;
    var home = SessionTrees.repo(root, m.projects());
    var checkout = SessionTrees.home(root, m.projects());
    if (checkout.isPresent()) {
      boolean main =
          home.map(g -> g.worktrees().getFirst().path().equals(checkout.get().path())).orElse(true);
      rows.add(
          line(
                  k,
                  Icons.GIT_BRANCH,
                  List.of(
                      k.text(checkout.get().label(), Type.SM)
                          .color(look.ink())
                          .maxLines(1)
                          .giveUp(1),
                      ui.spacer(),
                      k.text(main ? "Project directory" : "Worktree", Type.SM)
                          .color(look.muted())
                          .noWrap()))
              .tooltip("The session writes in " + checkout.get().path())
              .key("branch"));
      height += ENV_ROW;
    }
    var changed = GitPanel.changed(m);
    var lines = counts(s.changes().values());
    var said = new ArrayList<Node<Pad.Msg>>();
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
              .onPress(new GitPanel.ReviewAt(first.path(), first.staged()))
              .tooltip("Review changes");
    }
    rows.add(changes.key("changes"));
    height += ENV_ROW;
    rows.add(k.separator().key("rule"));
    height += 1;
    var busy = new ArrayList<SubAgentsView.Placed>();
    for (var placed : SubAgentsView.all(s)) {
      if (working(placed.agent())) {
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
      var a = placed.agent();
      rows.add(
          line(
                  k,
                  SubAgentsView.mark(a, k, true),
                  List.of(
                      k.text(title(a), Type.SM).color(look.ink()).maxLines(1).giveUp(1),
                      ui.spacer(),
                      k.text(a.seconds() == 0 ? "" : HarnessView.clock(a.seconds()), Type.SM)
                          .color(look.muted())
                          .noWrap(),
                      k.icon(Icons.CHEVRON_RIGHT, 14).color(look.muted())))
              .radius(t.radiusMd())
              .hover(Style.empty().background(k.hover()))
              .active(Style.empty().background(k.pressed()))
              .transition(Kit.COLORS)
              .onPress(new ShowAgent(s.id(), a.id()))
              .key("agent:" + placed.path()));
      height += ENV_ROW;
    }
    float pad = t.space(2);
    float gap = t.space(0.5f);
    height += (rows.size() - 1) * gap + 2 * pad;
    return k.popover(at, ENV_WIDTH, height, card(ui.column(rows).gap(gap), pad, k), close());
  }

  /** The "…" menu: Rename, Copy Session ID, Delete. */
  private static List<MenuEntry<Pad.Msg>> more(Pad.Model m) {
    var h = m.harness();
    var s = h.session();
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    out.add(
        MenuEntry.<Pad.Msg>item("Rename Session…", new Harness.RenameSession(s.id()))
            .icon(Icons.PENCIL));
    out.add(MenuEntry.<Pad.Msg>item("Copy Session ID", new Menus.Copy(s.id())).icon(Icons.COPY));
    out.add(MenuEntry.separator());
    out.add(
        MenuEntry.<Pad.Msg>item(
                "Delete Session…",
                new Alerts.Ask(
                    new Alerts.Alert(
                        "Delete this session?",
                        "Its conversation and what the agent remembers of it are deleted; the"
                            + " files it changed stay as they are.",
                        "Delete",
                        new Menus.DeleteSession(h.sessions().indexOf(s)))))
            .icon(Icons.TRASH)
            .destructive()
            .enabled(!s.busy()));
    return out;
  }

  private static Pad.Msg close() {
    return new Menus.CloseMenu();
  }

  /** {@code body} on a popover's card, {@code pad} inside its edge. */
  private static Node<Pad.Msg> card(Node.Box<Pad.Msg> body, float pad, Kit<Pad.Msg> k) {
    var t = k.theme();
    return body.padding(Insets.all(pad))
        .grow(1)
        .radius(t.radiusLg())
        .border(1, t.border())
        .background(t.card())
        .shadow(k.shadowLg());
  }

  /** A section's head in a popover: its name, and on the right a quieter count. */
  private static Node.Box<Pad.Msg> head(Kit<Pad.Msg> k, String name, String count) {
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
  private static Node.Box<Pad.Msg> line(Kit<Pad.Msg> k, Icon icon, List<Node<Pad.Msg>> content) {
    return line(k, k.icon(icon, 16).color(ChatLook.of(k.theme()).secondary()), content);
  }

  private static Node.Box<Pad.Msg> line(
      Kit<Pad.Msg> k, Node<Pad.Msg> lead, List<Node<Pad.Msg>> content) {
    var all = new ArrayList<Node<Pad.Msg>>(content.size() + 1);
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
  private static int[] counts(Iterable<FileChange> changes) {
    int a = 0;
    int r = 0;
    for (var c : changes) {
      var n = Diffs.counts(c);
      a += n[0];
      r += n[1];
    }
    return new int[] {a, r};
  }

  private static String name(Path p) {
    return p.getFileName() == null ? p.toString() : p.getFileName().toString();
  }

  private static final Path HOME = Path.of(System.getProperty("user.home", "/"));

  /** Folder {@code p} as a short path, the home folder as {@code ~}. */
  private static String where(Path p) {
    if (p == null) {
      return "/";
    }
    return p.startsWith(HOME) && !p.equals(HOME)
        ? "~/" + HOME.relativize(p)
        : p.equals(HOME) ? "~" : p.toString();
  }
}
