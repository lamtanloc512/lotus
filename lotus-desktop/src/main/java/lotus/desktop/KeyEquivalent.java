package lotus.desktop;

import java.util.Optional;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;

/**
 * A keystroke as a Cocoa menu shortcut: the key equivalent string and the modifier mask. Pure. Only
 * keystrokes with Command or Control become shortcuts; plain keys (Enter, Escape, letters) would steal
 * typing from text fields, so their menu items show no shortcut.
 *
 * @param key  the key equivalent: a lowercase character or a function-key character
 * @param mask the NSEventModifierFlags mask
 */
record KeyEquivalent(String key, long mask) {

    static final long SHIFT = 1L << 17;
    static final long CONTROL = 1L << 18;
    static final long OPTION = 1L << 19;
    static final long COMMAND = 1L << 20;

    static Optional<KeyEquivalent> of(Keystroke k) {
        if (!k.modifiers().contains(Modifier.META) && !k.modifiers().contains(Modifier.CONTROL)) {
            return Optional.empty();
        }
        var key = character(k.key());
        if (key.isEmpty()) {
            return Optional.empty();
        }
        long mask = 0;
        for (var m : k.modifiers()) {
            mask |= switch (m) {
                case SHIFT -> SHIFT;
                case CONTROL -> CONTROL;
                case ALT -> OPTION;
                case META -> COMMAND;
            };
        }
        return Optional.of(new KeyEquivalent(key.get(), mask));
    }

    private static Optional<String> character(KeyCode key) {
        var token = key.token();
        if (token.length() == 1) {
            return Optional.of(token); // a-z, 0-9
        }
        return Optional.ofNullable(switch (key) {
            case ENTER -> "\r";
            case TAB -> "\t";
            case ESCAPE -> "\u001b";
            case BACKSPACE -> "\u0008";
            case DELETE -> "\u007f";
            case SPACE -> " ";
            case MINUS -> "-";
            case EQUAL -> "=";
            case COMMA -> ",";
            case PERIOD -> ".";
            case SLASH -> "/";
            case SEMICOLON -> ";";
            case QUOTE -> "'";
            case BACKQUOTE -> "`";
            case BRACKET_LEFT -> "[";
            case BRACKET_RIGHT -> "]";
            case BACKSLASH -> "\\";
            case UP -> "";
            case DOWN -> "";
            case LEFT -> "";
            case RIGHT -> "";
            case HOME -> "";
            case END -> "";
            case PAGE_UP -> "";
            case PAGE_DOWN -> "";
            case F1 -> "";
            case F2 -> "";
            case F3 -> "";
            case F4 -> "";
            case F5 -> "";
            case F6 -> "";
            case F7 -> "";
            case F8 -> "";
            case F9 -> "";
            case F10 -> "";
            case F11 -> "";
            case F12 -> "";
            default -> null;
        });
    }
}
