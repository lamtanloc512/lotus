package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.agent.Todo;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Size;
import lotus.git.GitCli;
import lotus.git.GitPort;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.Bots;
import lotus.pad.agent.FilePreview;
import lotus.pad.agent.SessionStore;
import lotus.pad.agent.Timeline;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessPort;

/**
 * Lotuspad as the parity test starts it: on a folder, in the light or dark system theme, with its
 * macOS title bar drawn, the real git and processes, its sessions kept where the test says by a
 * clock that stands still, and nothing else kept between runs (no agent, no language servers, no
 * watcher, no hot exit). Lives in {@code lotus.pad} only to reach the package's {@link
 * Lotuspad#program} with an {@link Pad.Env}; it changes nothing in Lotuspad.
 */
public final class PadParity {

  private PadParity() {}

  /**
   * Lotuspad on {@code root} in the editor view, starting fresh, its key map file {@code keymap},
   * its sessions kept in {@code sessions}.
   */
  public static Program<Pad.Model, Pad.Msg> program(
      Path root, boolean dark, ProcessPort processes, Path keymap, SessionStore sessions) {
    var git = GitCli.onPath();
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            AgentPort.NONE,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            sessions,
            git.available() ? git : GitPort.NONE,
            processes,
            HotExit.Backups.NONE,
            Consoles.immediate(processes),
            HotExit.Backups.NONE,
            Extensions.NONE,
            Gallery.NONE);
    var base =
        Lotuspad.program(
            root,
            dark ? Theme.dark() : Theme.light(),
            Optional.empty(),
            env,
            PadView.Chrome.MAC,
            Prefs.DEFAULT,
            UserKeys.read(Optional.of(keymap), "", Platform.MAC),
            true);
    return new Program<>(
        base.init(),
        base.initCmd(),
        base.view(),
        (m, msg) ->
            msg instanceof Harness.Flip(var key) && key.startsWith(SPAWN)
                ? Next.of(spawned(m, key.substring(SPAWN.length())))
                : base.update().apply(m, msg),
        base.faults(),
        base.joins());
  }

  /**
   * The prefix of the one message the parity test adds: a flip whose key names a child and its
   * parent says the child was started by the parent, as a bot's session is; Lotuspad has no message
   * of its own for that.
   */
  private static final String SPAWN = "parity-spawn:";

  private static Pad.Model spawned(Pad.Model m, String pair) {
    var ids = pair.split("\n", 2);
    var h = m.harness();
    var bots = h.layout().bots().spawned(ids[0], new Bots.Spawned(ids[1], "reviewer"));
    return m.harness(h.layout(h.layout().bots(bots)));
  }

  /** The id of the session titled {@code title}. */
  private static String id(Pad.Model m, String title) {
    return m.harness().sessions().stream()
        .filter(s -> s.title().equals(title))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("no session " + title))
        .id();
  }

  /** Session {@code child} said to be started by session {@code parent}, both by title. */
  public static Pad.Msg spawn(Pad.Model m, String child, String parent) {
    return new Harness.Flip(SPAWN + id(m, child) + "\n" + id(m, parent));
  }

  /**
   * Opens {@code session}, worked in {@code root}, as read back from {@code file}, and shows it.
   */
  public static Pad.Msg reopen(Session session, Path root, String file) {
    return new Harness.Reopened(file, Result.ok(new SavedSession(session, root.toString(), 0)));
  }

  /** Shows the session whose id is {@code id}. */
  public static Pad.Msg pick(Pad.Model m, String id) {
    var h = m.harness();
    return new Harness.PickSession(h.sessions().indexOf(h.byId(id).orElseThrow()));
  }

  /** What the agent reported while running the session titled {@code title}. */
  public static Pad.Msg event(Pad.Model m, String title, AgentEvent event) {
    return new Harness.Event(id(m, title), event);
  }

  /** Pins the session titled {@code title} first in the sidebar, or unpins it. */
  public static Pad.Msg pin(Pad.Model m, String title, boolean on) {
    var id = id(m, title);
    return new Sidebar.Pin(id, m.harness().library().files().getOrDefault(id, ""), on);
  }

  /** Opens the sidebar's search, or closes it. */
  public static Pad.Msg search(boolean open) {
    return new Sidebar.Search(open);
  }

  /** Shows the editor rather than the agent's conversation. */
  public static Pad.Msg showEditor() {
    return new Harness.ShowView(Harness.View.EDITOR);
  }

  /** Shows the open Settings dialog's section named {@code section} (a {@code Section} name). */
  public static Pad.Msg settingsSection(String section) {
    return new Settings.Pick(Settings.Section.valueOf(section));
  }

  /** Opens {@code file} in a tab. */
  public static Pad.Msg open(Path file) {
    return new Pad.Open(file);
  }

  /** Types {@code text} into the Search page's files to include. */
  public static Pad.Msg include(String text) {
    return new ProjectSearch.Include(text);
  }

  /** Types {@code text} into the Search page's files to exclude. */
  public static Pad.Msg exclude(String text) {
    return new ProjectSearch.Exclude(text);
  }

  /** Unfolds or folds {@code folder} in the folder panel. */
  public static Pad.Msg toggle(Path folder) {
    return new Pad.Toggle(folder);
  }

  /**
   * Runs {@code line} as Lotuspad runs a task: by the user's login shell, in a terminal tab titled
   * {@code title}, in {@code folder}.
   */
  public static Pad.Msg run(String title, Path folder, String line) {
    return new Terminals.Run(
        title, folder, Tasks.command(line, System.getenv(), Platform.current()), false);
  }

  /** Whether the shown terminal's program still runs. */
  public static boolean terminalRunning(Pad.Model m) {
    return m.terminals().shown().map(Terminals.Tab::running).orElse(true);
  }

  /** The theme Lotuspad wears when the system is {@code system}. */
  public static Theme theme(Pad.Model m, Theme system) {
    return m.look(system).theme();
  }

  /**
   * Opens {@code session}, worked in {@code root}, as a session read back from disk, and shows it
   * beside the editor.
   */
  public static List<Pad.Msg> showChat(Session session, Path root) {
    return List.of(
        new Harness.Reopened("parity", Result.ok(new SavedSession(session, root.toString(), 0))),
        new Harness.ShowView(Harness.View.EDITOR),
        new Harness.ShowBeside(false));
  }

  /** Turns the turn whose request is item {@code index} of the session shown open or closed. */
  public static Pad.Msg flipTurn(Pad.Model m, int index) {
    return new Harness.Flip(Chat.turn(m.harness().session().id(), index));
  }

  /** Opens or closes the group of steps that starts with call {@code call} of the session shown. */
  public static Pad.Msg flipSteps(Pad.Model m, String call) {
    return new Harness.Flip(Chat.steps(m.harness().session().id(), call));
  }

  /** Opens or closes the thinking at item {@code index} of the session shown. */
  public static Pad.Msg flipThought(Pad.Model m, int index) {
    return new Harness.Flip(Chat.thought(m.harness().session().id(), index));
  }

  /** Opens {@code session}, worked in {@code root}, as a session read back from disk. */
  public static Pad.Msg reopen(Session session, Path root) {
    return new Harness.Reopened("parity", Result.ok(new SavedSession(session, root.toString(), 0)));
  }

  /** Shows the session shown in its header's tab named {@code tab} (a {@code Tab} name). */
  public static Pad.Msg showTab(Pad.Model m, String tab) {
    return new SessionHeader.ShowTab(session(m), SessionHeader.Tab.valueOf(tab));
  }

  /** Shows sub-agent {@code agent} of the session shown in its column, read-only. */
  public static Pad.Msg showSubAgent(Pad.Model m, String agent) {
    return new SessionHeader.ShowAgent(session(m), agent);
  }

  /** Shows the session shown's own conversation again. */
  public static Pad.Msg showRoot(Pad.Model m) {
    return new SessionHeader.ShowRoot(session(m));
  }

  /** The id of the session shown. */
  public static String session(Pad.Model m) {
    return m.harness().session().id();
  }

  /** Shows the Agent view, whose sidebar lists the projects and their sessions. */
  public static Pad.Msg showAgent() {
    return new Harness.ShowView(Harness.View.AGENT);
  }

  /** What {@code store} keeps, listed as at launch, at the time its clock reads. */
  public static Pad.Msg listed(SessionStore store) throws IOException {
    return new Harness.StoredListed(Result.ok(new Harness.Stored(store.list(), store.now())));
  }

  /** The plan {@code todos} reported by the session shown, as its agent would. */
  public static Pad.Msg plan(Pad.Model m, List<Todo> todos) {
    return new Harness.Event(m.harness().session().id(), new AgentEvent.Todos(todos));
  }

  /**
   * The Timeline's tab alone over {@code plan}, at the size the right panel gives it, folding as
   * the panel does.
   */
  public static Program<FilePreview, Pad.Msg> timeline(Timeline plan, Theme theme, Size size) {
    return Program.of(
        FilePreview.EMPTY.showTimeline(),
        (p, ui) ->
            ui.stack(
                ui.column(TimelineView.body(Optional.of(plan), p.folded(), new Kit<>(ui, theme)))
                    .size(size.width(), size.height())),
        (p, msg) -> Next.of(msg instanceof Harness.TimelineFold(var key) ? p.fold(key) : p));
  }

  /** Folds or opens task {@code key} of the Timeline alone. */
  public static Pad.Msg fold(String key) {
    return new Harness.TimelineFold(key);
  }
}
