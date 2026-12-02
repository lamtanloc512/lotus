package lotus.api;

/** A modifier key held with a keystroke. */
public enum Modifier {
    /** Control (⌃ on macOS). */
    CONTROL("ctrl", "⌃", "Ctrl"),
    /** Alt, Option on macOS (⌥). */
    ALT("alt", "⌥", "Alt"),
    /** Shift (⇧). */
    SHIFT("shift", "⇧", "Shift"),
    /** Command on macOS (⌘), the Windows key, Super on Linux. */
    META("cmd", "⌘", "Win");

    private final String token;
    private final String macLabel;
    private final String pcLabel;

    Modifier(String token, String macLabel, String pcLabel) {
        this.token = token;
        this.macLabel = macLabel;
        this.pcLabel = pcLabel;
    }

    /** How this modifier is written in a keystroke: {@code ctrl}, {@code alt}, {@code shift}, {@code cmd}. */
    public String token() {
        return token;
    }

    /** How this modifier is shown to users on {@code platform}: {@code ⌘} on macOS, {@code Ctrl} on Windows. */
    public String label(Platform platform) {
        return platform == Platform.MAC ? macLabel : (this == META && platform == Platform.LINUX ? "Super" : pcLabel);
    }
}
