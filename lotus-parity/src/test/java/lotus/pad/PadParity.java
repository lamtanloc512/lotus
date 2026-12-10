package lotus.pad;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.git.GitCli;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessPort;

/**
 * Lotuspad as the parity test starts it: on a folder, in the light or dark system theme, with its
 * macOS title bar drawn, the real git and processes, and nothing kept between runs (no agent, no
 * language servers, no watcher, no hot exit). Lives in {@code lotus.pad} only to reach the
 * package's {@link Lotuspad#program} with an {@link Pad.Env}; it changes nothing in Lotuspad.
 */
public final class PadParity {

  private PadParity() {}

  /**
   * Lotuspad on {@code root} in the editor view, starting fresh, its key map file {@code keymap}.
   */
  public static Program<Pad.Model, Pad.Msg> program(
      Path root, boolean dark, ProcessPort processes, Path keymap) {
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
            SessionStore.NONE,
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
}
