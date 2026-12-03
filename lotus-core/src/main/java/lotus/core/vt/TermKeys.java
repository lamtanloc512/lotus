package lotus.core.vt;

import java.util.Optional;
import java.util.Set;
import lotus.api.Cells;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;

/**
 * What a terminal sends its program for a key, a paste or the mouse, as xterm sends it. Pure.
 *
 * <p>Printable keys without Control are not encoded here: their text arrives as typed text (an input method, dead
 * keys and the layout's own characters included), except Alt with a letter where Alt sends Escape. Keys with
 * Command (⌘) are the application's.
 */
public final class TermKeys {

    private TermKeys() {
    }

    static final String ESC = "\u001b";

    /**
     * The bytes for {@code k}, as text, under the program's {@code modes}; nothing for a key the terminal does not
     * send (a printable key, whose text comes as typed, or a Command shortcut).
     *
     * @param altSendsEscape whether Alt with a key sends Escape first (Linux and Windows; on macOS Option types
     *                       characters unless the user asks for it)
     */
    public static Optional<String> key(Keystroke k, Set<Mode> modes, boolean altSendsEscape) {
        if (k.has(Modifier.META)) {
            return Optional.empty();
        }
        boolean ctrl = k.has(Modifier.CONTROL);
        boolean alt = k.has(Modifier.ALT);
        boolean shift = k.has(Modifier.SHIFT);
        int mod = 1 + (shift ? 1 : 0) + (alt ? 2 : 0) + (ctrl ? 4 : 0);
        boolean app = modes.contains(Mode.APP_CURSOR_KEYS);
        String prefix = alt && altSendsEscape ? ESC : "";
        var key = k.key();
        String out = switch (key) {
            case ENTER -> prefix + "\r";
            case TAB -> shift ? ESC + "[Z" : prefix + "\t";
            case BACKSPACE -> prefix + (ctrl ? "\b" : "\u007f");
            case ESCAPE -> prefix + ESC;
            case UP, DOWN, RIGHT, LEFT, HOME, END -> {
                char c = switch (key) {
                    case UP -> 'A';
                    case DOWN -> 'B';
                    case RIGHT -> 'C';
                    case LEFT -> 'D';
                    case HOME -> 'H';
                    default -> 'F';
                };
                yield mod > 1 ? ESC + "[1;" + mod + c : ESC + (app ? "O" : "[") + c;
            }
            case INSERT -> tilde(2, mod);
            case DELETE -> tilde(3, mod);
            case PAGE_UP -> tilde(5, mod);
            case PAGE_DOWN -> tilde(6, mod);
            case F1, F2, F3, F4 -> {
                char c = (char) ('P' + (key.ordinal() - KeyCode.F1.ordinal()));
                yield mod > 1 ? ESC + "[1;" + mod + c : ESC + "O" + c;
            }
            case F5 -> tilde(15, mod);
            case F6 -> tilde(17, mod);
            case F7 -> tilde(18, mod);
            case F8 -> tilde(19, mod);
            case F9 -> tilde(20, mod);
            case F10 -> tilde(21, mod);
            case F11 -> tilde(23, mod);
            case F12 -> tilde(24, mod);
            default -> printable(k, ctrl, alt && altSendsEscape);
        };
        return Optional.ofNullable(out);
    }

    private static String tilde(int n, int mod) {
        return ESC + "[" + n + (mod > 1 ? ";" + mod : "") + "~";
    }

    /** A printable key with Control (a control character) or with Alt that sends Escape; else nothing. */
    private static String printable(Keystroke k, boolean ctrl, boolean escape) {
        if (!k.key().printable()) {
            return null;
        }
        String ch = character(k.key(), k.has(Modifier.SHIFT));
        if (ctrl) {
            String c = control(k.key());
            return c == null ? null : (escape ? ESC : "") + c;
        }
        return escape && ch != null ? ESC + ch : null;
    }

    /** The control character Control with {@code key} sends, as xterm sends it. */
    static String control(KeyCode key) {
        String name = key.name();
        if (name.length() == 1 && Character.isLetter(name.charAt(0))) {
            return String.valueOf((char) (name.charAt(0) - 'A' + 1));
        }
        return switch (key) {
            case SPACE, DIGIT2 -> "\u0000";
            case BRACKET_LEFT, DIGIT3 -> ESC;
            case BACKSLASH, DIGIT4 -> "\u001c";
            case BRACKET_RIGHT, DIGIT5 -> "\u001d";
            case DIGIT6 -> "\u001e";
            case SLASH, MINUS, DIGIT7 -> "\u001f";
            case DIGIT8 -> "\u007f";
            default -> null;
        };
    }

    /** The character a printable key types on a US layout. */
    static String character(KeyCode key, boolean shift) {
        String name = key.name();
        if (name.length() == 1 && Character.isLetter(name.charAt(0))) {
            return shift ? name : name.toLowerCase(java.util.Locale.ROOT);
        }
        if (name.startsWith("DIGIT")) {
            char d = name.charAt(5);
            return shift ? String.valueOf(")!@#$%^&*(".charAt(d - '0')) : String.valueOf(d);
        }
        return switch (key) {
            case SPACE -> " ";
            case MINUS -> shift ? "_" : "-";
            case EQUAL -> shift ? "+" : "=";
            case COMMA -> shift ? "<" : ",";
            case PERIOD -> shift ? ">" : ".";
            case SLASH -> shift ? "?" : "/";
            case SEMICOLON -> shift ? ":" : ";";
            case QUOTE -> shift ? "\"" : "'";
            case BACKQUOTE -> shift ? "~" : "`";
            case BRACKET_LEFT -> shift ? "{" : "[";
            case BRACKET_RIGHT -> shift ? "}" : "]";
            case BACKSLASH -> shift ? "|" : "\\";
            default -> null;
        };
    }

    /**
     * What a paste sends: line breaks as carriage returns, as a typed Enter, and inside {@code ESC [200~} and
     * {@code ESC [201~} when the program asked for bracketed paste. The text cannot end the bracket early: its own
     * escape characters are dropped.
     */
    public static String paste(String text, Set<Mode> modes) {
        var body = text.replace("\r\n", "\r").replace('\n', '\r');
        if (!modes.contains(Mode.BRACKETED_PASTE)) {
            return body;
        }
        return ESC + "[200~" + body.replace(ESC, "") + ESC + "[201~";
    }

    /** Whether the program asked to hear the mouse. */
    public static boolean mouseWanted(Set<Mode> modes) {
        return modes.contains(Mode.MOUSE_PRESS) || modes.contains(Mode.MOUSE_DRAG) || modes.contains(Mode.MOUSE_ANY);
    }

    /**
     * What the program hears of {@code m}, under its {@code modes}: an SGR report ({@code ESC [<b;x;yM}) when it
     * asked for SGR, else the classic one (positions past 223 cannot be sent and are not); nothing when it did not
     * ask for the mouse, or for drags. The wheel is one report per whole line, {@code lines} rounded.
     *
     * @param lines the whole lines a wheel turn adds up to (the caller keeps the fractions)
     */
    public static Optional<String> mouse(Cells.Mouse m, Set<Mode> modes, int lines) {
        if (!mouseWanted(modes)) {
            return Optional.empty();
        }
        boolean sgr = modes.contains(Mode.MOUSE_SGR);
        int x = m.column() + 1;
        int y = m.row() + 1;
        return switch (m) {
            case Cells.Mouse.Press p -> report(sgr, buttons(p.modifiers()), x, y, true);
            case Cells.Mouse.Release _ -> sgr ? report(true, 0, x, y, false) : report(false, 3, x, y, true);
            case Cells.Mouse.Drag _ -> modes.contains(Mode.MOUSE_DRAG) || modes.contains(Mode.MOUSE_ANY)
                    ? report(sgr, 32, x, y, true) : Optional.empty();
            case Cells.Mouse.Wheel _ -> {
                if (lines == 0) {
                    yield Optional.empty();
                }
                var one = report(sgr, lines < 0 ? 64 : 65, x, y, true);
                yield one.map(r -> r.repeat(Math.abs(lines)));
            }
        };
    }

    private static int buttons(Set<Modifier> mods) {
        return (mods.contains(Modifier.SHIFT) ? 4 : 0) + (mods.contains(Modifier.ALT) ? 8 : 0)
                + (mods.contains(Modifier.CONTROL) ? 16 : 0);
    }

    private static Optional<String> report(boolean sgr, int button, int x, int y, boolean press) {
        if (sgr) {
            return Optional.of(ESC + "[<" + button + ";" + x + ";" + y + (press ? "M" : "m"));
        }
        if (x > 223 || y > 223) {
            return Optional.empty();
        }
        return Optional.of(ESC + "[M" + (char) (32 + button) + (char) (32 + x) + (char) (32 + y));
    }

    /**
     * What the wheel sends a full-screen program that did not ask for the mouse (on the alternate screen, with
     * alternate scroll): arrow keys, one per line. Nothing otherwise; the view scrolls its scrollback instead.
     */
    public static Optional<String> wheelAsKeys(Set<Mode> modes, boolean altScreen, int lines) {
        if (!altScreen || lines == 0 || mouseWanted(modes) || !modes.contains(Mode.ALTERNATE_SCROLL)) {
            return Optional.empty();
        }
        var key = Keystroke.of(lines < 0 ? KeyCode.UP : KeyCode.DOWN);
        return key(key, modes, false).map(s -> s.repeat(Math.abs(lines)));
    }
}
