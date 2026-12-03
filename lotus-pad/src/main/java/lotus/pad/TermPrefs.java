package lotus.pad;

import lotus.api.Platform;

/**
 * The terminal panel's settings. Value type, kept in {@link Prefs}.
 *
 * @param scrollback   the rows a new terminal keeps after they scroll off the top ({@link #SCROLLBACKS})
 * @param optionAsMeta Option (Alt) with a key sends Escape and the key, as Meta, for Emacs and readline; off on macOS
 *                     by default, where Option types characters (ö, €) as in Terminal.app
 * @param clipboard    a program may write the clipboard (OSC 52, as tmux and vim do over ssh); off by default
 */
record TermPrefs(int scrollback, boolean optionAsMeta, boolean clipboard) {

    /** The scrollback sizes Settings offers. */
    static final java.util.List<Integer> SCROLLBACKS = java.util.List.of(1_000, 10_000, 100_000);

    static final TermPrefs DEFAULT = new TermPrefs(lotus.core.vt.Screen.DEFAULT_SCROLLBACK,
            Platform.current() != Platform.MAC, false);

    TermPrefs {
        scrollback = Math.clamp(scrollback, 0, 1_000_000);
    }

    TermPrefs scrollback(int rows) {
        return new TermPrefs(rows, optionAsMeta, clipboard);
    }

    TermPrefs optionAsMeta(boolean on) {
        return new TermPrefs(scrollback, on, clipboard);
    }

    TermPrefs clipboard(boolean on) {
        return new TermPrefs(scrollback, optionAsMeta, on);
    }
}
