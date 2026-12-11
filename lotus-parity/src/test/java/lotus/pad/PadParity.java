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
    return Lotuspad.program(
        root,
        dark ? Theme.dark() : Theme.light(),
        Optional.empty(),
        env,
        PadView.Chrome.MAC,
        Prefs.DEFAULT,
        UserKeys.read(Optional.of(keymap), "", Platform.MAC),
        true);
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
