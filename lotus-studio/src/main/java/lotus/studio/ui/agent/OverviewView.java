package lotus.studio.ui.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import lotus.agent.Session;
import lotus.agent.Todo;
import lotus.agent.setup.Item;
import lotus.agent.setup.Target;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.ContextUse;
import lotus.studio.domain.agent.FilePreview;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.agent.Overview;
import lotus.studio.domain.agent.SessionTrees;
import lotus.studio.domain.agent.TimelineMessage;
import lotus.studio.domain.agent.TimelinePanel;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.review.ReviewMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.setup.SetupMessage;
import lotus.studio.ui.bots.BotRows;
import lotus.studio.ui.files.FileSymbols;
import lotus.studio.ui.git.GitMarks;

/**
 * The Agent view's right-hand panel, the session's overview: its tabs, the Overview and the
 * Timeline ({@link TimelineView}, ADR 0124); the Overview shows the session in numbers (how full
 * the model's window is, its id, the model and effort, the mode, its requests and tool calls, what
 * it wrote, the files it changed), its newest plan with each step's mark, its sub-agents, the
 * commands it left running in the background and those it ran, what the setup hands its runs, and
 * the files it changed with Review ({@link Overview}). Each section folds by its head. Pure view.
 */
public final class OverviewView {

  private OverviewView() {}

  /** The panel for {@code s}, as the Editor view shows it beside the code. */
  public static Node.Box<Message> panel(Studio s, Kit<Message> k) {
    return panel(s, k, false);
  }

  /**
   * The panel for {@code s}; with {@code files}, as the Agent view shows it, a tab after the
   * Overview and Timeline for each file the session has open, the shown one in the body ({@link
   * FilePreviewView}, ADR 0140).
   */
  public static Node.Box<Message> panel(Studio s, Kit<Message> k, boolean files) {
    var open = files ? s.agent().preview() : FilePreview.EMPTY;
    var shown = open.current();
    if (shown.isEmpty()) {
      return sectioned(s, k, open);
    }
    return FilePreviewView.panel(s, open, shown.get(), () -> strip(false, open, k), k);
  }

  private static Node.Box<Message> sectioned(Studio s, Kit<Message> k, FilePreview open) {
    var ui = k.ui();
    var t = k.theme();
    var session = s.agent().session();
    var sections = new ArrayList<Node.Keyed<Message>>();
    var id = session.id();
    sections.add(
        section(s, k, Overview.Section.SESSION, "Session", "", none(k), () -> facts(s, k)));
    var trees =
        s.folder()
            .root()
            .map(root -> SessionTrees.of(session, root, s.pickers().checkouts()))
            .orElse(List.of());
    if (!trees.isEmpty()) {
      sections.add(
          section(
              s,
              k,
              Overview.Section.WORKTREES,
              "Worktrees",
              SessionTrees.count(trees),
              none(k),
              () -> treeRows(trees, k)));
    }
    var bots = s.crew().state();
    if (!bots.bots().isEmpty()) {
      sections.add(
          section(
              s,
              k,
              Overview.Section.BOTS,
              "Bots",
              BotRows.count(bots, id),
              k.iconButton(Icons.PLUS, (Message) new BotsMessage.New(), Kit.Size.XS, "New Bot"),
              () -> BotRows.rows(bots, id, k)));
    }
    plan(session)
        .ifPresent(todos ->
            sections.add(
                section(
                    s,
                    k,
                    Overview.Section.PLAN,
                    "Plan",
                    count(todos),
                    none(k),
                    () -> steps(todos, k))));
    var agents = Overview.agents(session);
    if (!agents.isEmpty()) {
      sections.add(
          section(
              s,
              k,
              Overview.Section.AGENTS,
              "Sub-agents",
              Overview.tally(agents.stream().map(Overview.Placed::agent).toList()),
              none(k),
              () -> agentRows(id, agents, k)));
    }
    var background = Overview.background(session.items(), s.agent().library().readBack(id));
    if (!background.isEmpty()) {
      long running = background.stream().filter(b -> b.state() == Overview.Task.RUNNING).count();
      sections.add(
          section(
              s,
              k,
              Overview.Section.BACKGROUND,
              "Background",
              running == 0 ? String.valueOf(background.size()) : running + " running",
              none(k),
              () -> backgroundRows(id, background, k)));
    }
    var customize = customize(s);
    sections.add(
        section(
            s,
            k,
            Overview.Section.CUSTOMIZE,
            "Customize",
            customize.isEmpty() ? "" : String.valueOf(Overview.count(customize)),
            k.iconButton(
                Icons.SETTINGS,
                (Message) new SettingsMessage.ShowAt(Setting.Section.SETUP),
                Kit.Size.XS,
                "Skills & MCP"),
            () -> customizeRows(customize, k)));
    var commands = Overview.commands(session.items());
    if (!commands.isEmpty()) {
      sections.add(
          section(
              s,
              k,
              Overview.Section.COMMANDS,
              "Commands",
              String.valueOf(commands.size()),
              none(k),
              () -> commandRows(id, commands, k)));
    }
    var changed = changed(s);
    sections.add(
        section(
            s,
            k,
            Overview.Section.CHANGES,
            "Changes",
            changed.isEmpty() ? "" : changed.size() == 1 ? "1 file" : changed.size() + " files",
            changed.isEmpty()
                ? none(k)
                : k.button(
                    "Review",
                    (Message) new ReviewMessage.OpenGit(GitRules.pathOf(changed.getFirst())),
                    Kit.Variant.GHOST,
                    Kit.Size.XS),
            () -> gitRows(s, session, changed, k)));
    boolean timeline = TimelinePanel.showsTimeline(s.agent(), session.id());
    var body =
        timeline
            ? TimelineView.panel(s, k).grow(1).key("timeline")
            : ui.column(sections).scrollY().grow(1).height(0).clip().key("sections");
    return ui.column(strip(timeline, open, k).key("strip"), k.separator().key("rule"), body)
        .background(t.background());
  }

  /**
   * The tabs, the Overview and the Timeline (ADR 0124) and the files open beside the chat (ADR
   * 0140), and the button that reads the setup.
   */
  private static Node<Message> strip(boolean timeline, FilePreview open, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    boolean overview = !timeline && !open.viewing();
    var tabs = new ArrayList<Node.Keyed<Message>>(2 + open.tabs().size());
    tabs.addAll(
        List.<Node.Keyed<Message>>of(
            k.tab(
                    k.tabIcon(Icons.LIST, overview),
                    "Overview",
                    overview,
                    false,
                    ui.row(),
                    (Message) new TimelineMessage.Overview())
                .key("overview"),
            k.tab(
                    k.tabIcon(Icons.LIST_TREE, timeline),
                    "Timeline",
                    timeline,
                    false,
                    ui.row(),
                    (Message) new TimelineMessage.Show())
                .key("timeline")));
    tabs.addAll(FilePreviewView.tabs(open, k));
    var reload =
        k.iconButton(
            Icons.REFRESH,
            (Message) new SetupMessage.Reload(),
            Kit.Size.XS,
            "Read the plugins, servers, skills and commands from disk again");
    return ui.row(
            ui.row(tabs)
                .wraps()
                .gap(t.space(1))
                .align(Align.CENTER)
                .grow(1)
                .access(Access.of(Role.TAB_LIST).label("Agent files"))
                .key("tabs"),
            reload.key("reload"))
        .gap(t.space(1))
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(2), t.space(2)));
  }

  /**
   * A section: its head (a chevron, its title, a count and its own action), which folds it when
   * pressed, then its body, drawn only while it is open.
   */
  private static Node.Keyed<Message> section(
      Studio s,
      Kit<Message> k,
      Overview.Section which,
      String title,
      String count,
      Node<Message> action,
      Supplier<Node<Message>> body) {
    var ui = k.ui();
    var t = k.theme();
    var key = Overview.key(s.agent().session().id(), which);
    boolean open = s.agent().open(key, true);
    var head =
        ui.row(
                k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12)
                    .color(t.mutedForeground()),
                k.text(title, Type.XS)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground())
                    .noWrap(),
                k.text(count, Type.XS).color(t.mutedForeground()).maxLines(1).grow(1),
                action)
            .gap(t.space(1.5f))
            .align(Align.CENTER)
            .height(k.metrics(Kit.Size.SM).height())
            .padding(Insets.symmetric(t.space(1), t.space(4)))
            .hover(Style.empty().background(k.hover()))
            .onPress(new AgentMessage.Flip(key))
            .access(Access.of(Role.BUTTON).label((open ? "Fold " : "Open ") + title));
    var column =
        open
            ? ui.column(
                head,
                ui.column(body.get()).padding(Insets.of(0, t.space(4), t.space(3), t.space(4))))
            : ui.column(head);
    return column.background(t.background()).key(which.name());
  }

  private static Node<Message> none(Kit<Message> k) {
    return k.ui().row();
  }

  /** The longest list a section draws before it says how many more there are. */
  static final int SHOWN = 40;

  /**
   * The session's sub-agents, each under its parent: its mark, name and task; a press shows its
   * transcript.
   */
  private static Node<Message> agentRows(
      String session, List<Overview.Placed> agents, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var p : agents.subList(0, Math.min(SHOWN, agents.size()))) {
      var a = p.agent();
      rows.add(
          ui.row(
                  SessionHeaderView.mark(a, k),
                  k.text(a.name().isBlank() ? a.role() : a.name(), Type.XS)
                      .fontWeight(FontWeight.MEDIUM)
                      .color(t.foreground())
                      .noWrap(),
                  k.text(a.task(), Type.XS).color(t.mutedForeground()).maxLines(1).grow(1))
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(Insets.of(t.space(1), t.space(1), t.space(1), t.space(1 + 3 * p.depth())))
              .radius(t.radiusSm())
              .hover(Style.empty().background(k.hover()))
              .onPress(new HeaderMessage.ShowAgent(session, a.id()))
              .tooltip(a.task())
              .key(a.id() + "@" + p.depth()));
    }
    more(rows, agents.size(), k);
    return ui.column(rows).gap(t.space(0.5f));
  }

  /**
   * The commands the session left running, newest first: how each does, its name and its command
   * line; a press shows the call that started it.
   */
  private static Node<Message> backgroundRows(
      String session, List<Overview.Background> tasks, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var b : tasks.subList(0, Math.min(SHOWN, tasks.size()))) {
      Node<Message> mark =
          switch (b.state()) {
            case RUNNING -> k.spinner(12, t.info());
            case ENDED -> k.icon(Icons.CHECK, 13).color(t.success());
            case STOPPED -> k.icon(Icons.SQUARE, 11).color(t.mutedForeground());
            case FAILED -> k.icon(Icons.X, 13).color(t.destructive());
          };
      rows.add(
          ui.row(
                  mark,
                  ui.column(
                          k.text(b.name(), Type.XS)
                              .fontWeight(FontWeight.MEDIUM)
                              .color(t.foreground())
                              .maxLines(1),
                          k.text(b.command(), Type.XS)
                              .fontFamily(t.fonts().mono())
                              .color(t.mutedForeground())
                              .maxLines(1))
                      .grow(1)
                      .giveUp(1),
                  k.text(b.state().label(), Type.XS).color(t.mutedForeground()).noWrap())
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(Insets.all(t.space(1)))
              .radius(t.radiusSm())
              .hover(Style.empty().background(k.hover()))
              .onPress(new HeaderMessage.Open(session, b.item()))
              .tooltip(b.command())
              .key(b.name()));
    }
    more(rows, tasks.size(), k);
    return ui.column(rows).gap(t.space(0.5f));
  }

  /** The commands the session ran, newest first, each with how it ended; a press shows its call. */
  private static Node<Message> commandRows(
      String session, List<Overview.Command> commands, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var c : commands.subList(0, Math.min(SHOWN, commands.size()))) {
      Node<Message> mark =
          switch (c.state()) {
            case RUNNING -> k.spinner(12, t.info());
            case ASKING -> k.icon(Icons.HAND, 13).color(t.warning());
            case DONE -> k.icon(Icons.CHECK, 13).color(t.success());
            case FAILED -> k.icon(Icons.X, 13).color(t.destructive());
            case DENIED -> k.icon(Icons.SQUARE, 11).color(t.mutedForeground());
          };
      rows.add(
          ui.row(
                  mark,
                  k.text(c.command().isBlank() ? "(no command)" : c.command(), Type.XS)
                      .fontFamily(t.fonts().mono())
                      .color(t.foreground())
                      .maxLines(1)
                      .grow(1))
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(Insets.all(t.space(1)))
              .radius(t.radiusSm())
              .hover(Style.empty().background(k.hover()))
              .onPress(new HeaderMessage.Open(session, c.item()))
              .tooltip(c.command())
              .key(c.item()));
    }
    more(rows, commands.size(), k);
    return ui.column(rows).gap(t.space(0.5f));
  }

  /**
   * The checkouts the session works in ({@link SessionTrees}), its own first: each its branch,
   * where it is beside the session's own, and the files the session changed there; a press opens it
   * as the folder.
   */
  private static Node<Message> treeRows(List<SessionTrees.Tree> trees, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var home = trees.getFirst().worktree().path();
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var w : trees) {
      var path = w.worktree().path();
      var where = SessionTrees.shown(path, home) + (w.home() ? "  ·  this session's folder" : "");
      var row =
          ui.row(
                  k.icon(Icons.GIT_BRANCH, 13)
                      .color(w.home() ? t.foreground() : t.mutedForeground()),
                  ui.column(
                          k.text(w.label() + (w.detached() ? " (detached)" : ""), Type.XS)
                              .fontFamily(t.fonts().mono())
                              .fontWeight(FontWeight.MEDIUM)
                              .color(t.foreground())
                              .maxLines(1)
                              .keepEnd(),
                          k.text(where, Type.XS).color(t.mutedForeground()).maxLines(1).keepEnd())
                      .width(0)
                      .grow(1),
                  k.text(
                          w.files() == 0 ? "" : w.files() == 1 ? "1 file" : w.files() + " files",
                          Type.XS)
                      .color(t.mutedForeground())
                      .noWrap())
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(Insets.all(t.space(1)))
              .radius(t.radiusSm())
              .hover(Style.empty().background(k.hover()))
              .tooltip(path.toString());
      rows.add((w.home() ? row : row.onPress(new FilesMessage.Open(path))).key(path.toString()));
    }
    return ui.column(rows).gap(t.space(0.5f));
  }

  /** What git says is changed in the open folder's repository, as the Git page lists it. */
  private static List<Git.Entry> changed(Studio s) {
    return s.git()
        .repo()
        .map(r -> r.status().entries().stream().filter(e -> !(e instanceof Git.Ignored)).toList())
        .orElse(List.of());
  }

  /**
   * The files git says are changed in the open folder's repository: a row a file, its picture,
   * name, folder and the letter of its change in its tint; a press opens its diff (a conflict or a
   * folder, the file). Without a repository, or with nothing changed, a line says so.
   */
  private static Node<Message> gitRows(
      Studio s, lotus.agent.Session session, List<Git.Entry> changed, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    if (s.git().repo().isEmpty()) {
      return k.text("Not a git repository", Type.XS).color(t.mutedForeground());
    }
    if (changed.isEmpty()) {
      int made = session.changes().size();
      return k.text(
              made == 0
                  ? "No changes: the working tree matches HEAD"
                  : "No uncommitted changes. The session's "
                      + (made == 1 ? "file was" : made + " files were")
                      + " committed or put back.",
              Type.XS)
          .color(t.mutedForeground());
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var e : changed.subList(0, Math.min(SHOWN, changed.size()))) {
      var path = GitRules.pathOf(e);
      boolean folder = path.endsWith("/");
      var bare = folder ? path.substring(0, path.length() - 1) : path;
      int slash = bare.lastIndexOf('/');
      var name = slash < 0 ? bare : bare.substring(slash + 1);
      boolean staged = !e.unstaged();
      var tint = GitMarks.color(Git.Tint.of(e), t);
      Message open =
          e instanceof Git.Unmerged || folder
              ? new GitPageMessage.OpenFile(path)
              : new GitPageMessage.OpenDiff(path, staged);
      rows.add(
          ui.row(
                  folder
                      ? k.icon(Icons.FOLDER, 14).color(t.mutedForeground())
                      : FileSymbols.file(k, name),
                  ui.row(
                          k.text(name, Type.XS).color(tint).noWrap(),
                          k.text(slash < 0 ? "" : bare.substring(0, slash), Type.XS)
                              .color(t.mutedForeground())
                              .maxLines(1)
                              .keepEnd()
                              .grow(1))
                      .gap(t.space(1.5f))
                      .align(Align.CENTER)
                      .grow(1)
                      .giveUp(1),
                  k.text(GitRules.letter(e, staged), Type.XS)
                      .fontFamily(t.fonts().mono())
                      .color(tint)
                      .noWrap())
              .gap(t.space(2))
              .align(Align.CENTER)
              .padding(Insets.all(t.space(1)))
              .radius(t.radiusSm())
              .hover(Style.empty().background(k.hover()))
              .onPress(open)
              .tooltip(staged ? "Staged: " + path : path)
              .key(path + (staged ? ":staged" : "")));
    }
    more(rows, changed.size(), k);
    return ui.column(rows).gap(t.space(0.5f));
  }

  /** What the setup hands the chosen provider's runs, by kind. */
  private static Map<Item.Kind, List<String>> customize(Studio s) {
    var target = Target.of(Model.of(s.settings()).provider()).orElse(Target.LOTUS);
    return Overview.customize(s.setup().snapshot().effective(target));
  }

  /** Each kind of what the setup hands a run: its title and names. */
  private static Node<Message> customizeRows(Map<Item.Kind, List<String>> kinds, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    if (kinds.isEmpty()) {
      return k.text(
              "No MCP server, skill, command or subagent is on for this provider. Skills & MCP"
                  + " adds them.",
              Type.XS)
          .color(t.mutedForeground());
    }
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var e : kinds.entrySet()) {
      rows.add(
          ui.row(
                  label(e.getKey().title(), k),
                  k.text(String.join(", ", e.getValue()), Type.XS)
                      .color(t.foreground())
                      .maxLines(3)
                      .grow(1))
              .align(Align.START)
              .key(e.getKey().name()));
    }
    return ui.column(rows).gap(t.space(2));
  }

  /** A line that says how many of {@code total} the list leaves out. */
  private static void more(List<Node.Keyed<Message>> rows, int total, Kit<Message> k) {
    if (total > SHOWN) {
      rows.add(
          k.ui()
              .row(
                  k.text("… " + (total - SHOWN) + " more", Type.XS)
                      .color(k.theme().mutedForeground()))
              .padding(Insets.all(k.theme().space(1)))
              .key("more"));
    }
  }

  /** The session as label and value, row by row, under the bar of how full its window is. */
  private static Node<Message> facts(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var a = s.agent();
    var session = a.session();
    var use = ContextUse.of(session.usage(), a.model());
    int requests = 0;
    int tools = 0;
    for (var item : session.items()) {
      switch (item) {
        case Session.User _ -> requests++;
        case Session.Tool _ -> tools++;
        default -> {}
      }
    }
    int changed = session.changes().size();
    var facts = new LinkedHashMap<String, String>();
    facts.put(
        "Model",
        AgentView.modelName(a.model()) + "  ·  " + AgentView.effortLabel(a.effort()) + " effort");
    facts.put("Mode", AgentView.modeName(session.mode()));
    facts.put(
        "Turns",
        requests
            + (requests == 1 ? " request" : " requests")
            + "  ·  "
            + tools
            + (tools == 1 ? " tool call" : " tool calls"));
    facts.put("Output", ContextUse.tokens(session.usage().output()) + " tokens written");
    facts.put("Files", changed == 0 ? "None changed" : changed + " changed");
    var rows = new ArrayList<Node.Keyed<Message>>();
    float used = (float) use.fraction();
    var color =
        switch (use.level()) {
          case NORMAL -> t.mutedForeground();
          case WARNING -> t.warning();
          case DANGER -> t.destructive();
        };
    rows.add(
        ui.column(
                ui.row(
                    k.text("Context", Type.XS).color(t.mutedForeground()).grow(1),
                    k.text(
                            use.line()
                                + (use.known() && use.counted()
                                    ? "  ·  " + use.percent() + "%"
                                    : ""),
                            Type.XS)
                        .color(t.foreground())
                        .noWrap()),
                ui.row(
                        ui.row().width(0).grow(used).background(color),
                        ui.row().width(0).grow(1 - used))
                    .height(4)
                    .radius(2)
                    .background(t.muted())
                    .clip())
            .gap(t.space(1.5f))
            .key("context"));
    rows.add(
        ui.row(
                label("Session", k),
                k.text(session.id(), Type.XS)
                    .color(t.foreground())
                    .fontFamily(t.fonts().mono())
                    .maxLines(1)
                    .grow(1),
                k.iconButton(
                    Icons.COPY,
                    new AgentMessage.CopyCode(session.id()),
                    Kit.Size.XS,
                    "Copy the session's id"))
            .align(Align.CENTER)
            .key("session-id"));
    for (var e : facts.entrySet()) {
      rows.add(
          ui.row(label(e.getKey(), k), k.text(e.getValue(), Type.XS).color(t.foreground()).grow(1))
              .align(Align.START)
              .key(e.getKey()));
    }
    return ui.column(rows).gap(t.space(2.5f));
  }

  private static Node<Message> label(String text, Kit<Message> k) {
    var t = k.theme();
    return k.text(text, Type.XS).color(t.mutedForeground()).width(t.space(16));
  }

  /** The steps of the newest plan {@code s} made, or empty while it made none. */
  static Optional<List<Todo>> plan(Session s) {
    var items = s.items();
    for (int i = items.size() - 1; i >= 0; i--) {
      if (items.get(i) instanceof Session.Plan(var todos) && !todos.isEmpty()) {
        return Optional.of(todos);
      }
    }
    return Optional.empty();
  }

  /** The plan's count: steps done of all. */
  static String count(List<Todo> todos) {
    long done = todos.stream().filter(x -> x.state() == Todo.State.DONE).count();
    return done + "/" + todos.size();
  }

  /** A plan's steps, each with its mark. */
  private static Node<Message> steps(List<Todo> todos, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    int i = 0;
    for (var todo : todos) {
      Node<Message> mark =
          switch (todo.state()) {
            case DONE -> k.icon(Icons.CHECK, 13).color(t.success());
            case ACTIVE ->
                ui.stack(
                    k.icon(Icons.CIRCLE, 13).color(t.info()),
                    k.icon(Icons.DOT, 13).color(t.info()));
            case PENDING -> k.icon(Icons.CIRCLE, 13).color(t.border());
          };
      rows.add(
          ui.row(
                  mark,
                  k.text(todo.text(), Type.XS)
                      .color(todo.state() == Todo.State.DONE ? t.mutedForeground() : t.foreground())
                      .grow(1))
              .gap(t.space(2))
              .align(Align.START)
              .key(i++));
    }
    return ui.column(rows).gap(t.space(1.5f));
  }
}
