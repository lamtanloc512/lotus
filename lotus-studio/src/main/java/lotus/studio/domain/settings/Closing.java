package lotus.studio.domain.settings;

import java.util.Objects;
import lotus.api.Platform;

/**
 * What closing does: whether ⌘Q asks to be pressed again, what closing a tab does when none is
 * open, and whether a file deleted on disk closes its tab. Value type.
 *
 * @param confirmQuit ⌘Q asks to be pressed again, even with every file saved
 * @param noTabs what closing a tab does when none is open
 * @param closeOnDelete a file deleted on disk closes its tab, unless it holds unsaved changes
 */
public record Closing(boolean confirmQuit, NoTabs noTabs, boolean closeOnDelete) {

  /** Nothing asked, the platform's way with no tabs, deleted files' tabs kept. */
  public static final Closing DEFAULT = new Closing(false, NoTabs.PLATFORM_DEFAULT, false);

  public Closing {
    Objects.requireNonNull(noTabs, "noTabs");
  }

  /** What closing a tab does when none is open. */
  public enum NoTabs {
    /** Close the window on Windows and Linux, keep it on macOS. */
    PLATFORM_DEFAULT,
    /** Close the window, and so quit. */
    CLOSE_WINDOW,
    /** Keep the window open. */
    KEEP_WINDOW_OPEN
  }

  public Closing confirmQuit(boolean on) {
    return new Closing(on, noTabs, closeOnDelete);
  }

  public Closing noTabs(NoTabs n) {
    return new Closing(confirmQuit, n, closeOnDelete);
  }

  public Closing closeOnDelete(boolean on) {
    return new Closing(confirmQuit, noTabs, on);
  }

  /** Whether closing a tab with none open closes the window (and so quits) on {@code platform}. */
  public boolean closesWindow(Platform platform) {
    return switch (noTabs) {
      case CLOSE_WINDOW -> true;
      case KEEP_WINDOW_OPEN -> false;
      case PLATFORM_DEFAULT -> platform != Platform.MAC;
    };
  }
}
