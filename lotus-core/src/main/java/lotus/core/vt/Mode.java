package lotus.core.vt;

import java.util.EnumSet;
import java.util.Set;

/**
 * The switches a program sets with SM and RM (CSI h and l), as far as the screen or the host needs to know
 * them. The host reads {@link Screen#modes()} to encode keys and mouse events.
 */
public enum Mode {
    /** DECCKM, private 1: arrow keys send {@code ESC O A} instead of {@code ESC [ A}. */
    APP_CURSOR_KEYS(1),
    /** DECSCNM, private 5: the whole screen is drawn with foreground and background swapped. */
    REVERSE_VIDEO(2),
    /** DECOM, private 6: cursor addresses are relative to the scroll region. */
    ORIGIN(4),
    /** DECAWM, private 7: a character past the last column wraps to the next line. On at start. */
    AUTOWRAP(8),
    /** DECTCEM, private 25. On at start. */
    CURSOR_VISIBLE(16),
    /** Private 1000: report button presses and releases. */
    MOUSE_PRESS(32),
    /** Private 1002: also report motion while a button is down. */
    MOUSE_DRAG(64),
    /** Private 1003: report all motion. */
    MOUSE_ANY(128),
    /** Private 1004: report focus in and out. */
    FOCUS_EVENTS(256),
    /** Private 1006: encode mouse reports as SGR sequences. */
    MOUSE_SGR(512),
    /** Private 1007: on the alternate screen, the wheel sends arrow keys. */
    ALTERNATE_SCROLL(1024),
    /** Private 2004: pasted text is wrapped in {@code ESC [ 200 ~} and {@code ESC [ 201 ~}. */
    BRACKETED_PASTE(2048),
    /** Private 2026: the program is mid-update; the host may hold the frame. */
    SYNC_OUTPUT(4096),
    /** IRM, ANSI 4: printing pushes the cells right instead of overwriting. */
    INSERT(8192),
    /** LNM, ANSI 20: a line feed also returns the carriage. */
    NEWLINE(16384),
    /** DECKPAM and DECKPNM ({@code ESC =} and {@code ESC >}): the keypad sends application sequences. */
    APP_KEYPAD(32768);

    final int bit;

    Mode(int bit) {
        this.bit = bit;
    }

    static final int DEFAULTS = AUTOWRAP.bit | CURSOR_VISIBLE.bit;

    static Set<Mode> of(int bits) {
        var out = EnumSet.noneOf(Mode.class);
        for (var m : values()) {
            if ((bits & m.bit) != 0) {
                out.add(m);
            }
        }
        return out;
    }
}
