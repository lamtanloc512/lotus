package lotus.pad.terminal;

import java.util.List;
import lotus.api.Platform;
import lotus.core.vt.Screen;

/**
 * The terminal panel's settings. Value type, kept in {@code Prefs}.
 *
 * @param scrollback the rows a new terminal keeps after they scroll off the top ({@link
 *     #SCROLLBACKS})
 * @param optionAsMeta Option (Alt) with a key sends Escape and the key, as Meta, for Emacs and
 *     readline; off on macOS by default, where Option types characters (ö, €) as in Terminal.app
 * @param clipboard a program may write the clipboard (OSC 52, as tmux and vim do over ssh); off by
 *     default
 */
public record TermPrefs(int scrollback, boolean optionAsMeta, boolean clipboard) {

  /** The setting that names the shell a new terminal runs. */
  public static final String SHELL = "terminal.shell";

  /** The setting that adds variables to a new terminal's environment. */
  public static final String ENV = "terminal.env";

  /** The setting that runs a project's activate script in a new terminal. */
  public static final String DETECT_VENV = "terminal.detect_venv";

  /** The scrollback sizes Settings offers. */
  static final List<Integer> SCROLLBACKS = List.of(1_000, 10_000, 100_000);

  public static final TermPrefs DEFAULT =
      new TermPrefs(Screen.DEFAULT_SCROLLBACK, Platform.current() != Platform.MAC, false);

  public TermPrefs {
    scrollback = Math.clamp(scrollback, 0, 1_000_000);
  }

  public TermPrefs scrollback(int rows) {
    return new TermPrefs(rows, optionAsMeta, clipboard);
  }

  public TermPrefs optionAsMeta(boolean on) {
    return new TermPrefs(scrollback, on, clipboard);
  }

  public TermPrefs clipboard(boolean on) {
    return new TermPrefs(scrollback, optionAsMeta, on);
  }
}
