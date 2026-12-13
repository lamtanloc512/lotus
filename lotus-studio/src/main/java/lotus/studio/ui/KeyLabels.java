package lotus.studio.ui;

import lotus.api.Platform;
import lotus.studio.domain.commands.Keymap;

/**
 * Keys written for the person at this machine, in the views' hints and tooltips (ADR 0135): {@code
 * mod-o} is {@code ⌘O} on macOS and {@code Ctrl+O} on Linux and Windows, as the key map writes them
 * ({@link Keymap.Keys#label}). The platform is the process's, fixed while it runs.
 */
public final class KeyLabels {

  private KeyLabels() {}

  private static final Platform PLATFORM = Platform.current();

  /** {@code keys}, written as a key map file writes them ({@code mod-shift-p}), as shown here. */
  public static String of(String keys) {
    return Keymap.Keys.parse(keys).label(PLATFORM);
  }
}
