package lotus.desktop;

import io.github.humbleui.jwm.EventMouseScroll;
import io.github.humbleui.jwm.Key;
import io.github.humbleui.jwm.KeyModifier;
import java.util.EnumSet;
import java.util.Optional;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.core.Interaction;
import lotus.core.Point;

/** Translates JWM's input events into lotus ones: keys and modifier masks, wheel and trackpad scrolls. Pure. */
final class JwmInput {

    private JwmInput() {
    }

    /** The keystroke for {@code key} held with the JWM modifier mask {@code modifiers}; none for bare modifiers. */
    static Optional<Keystroke> keystroke(Key key, int modifiers) {
        return code(key).map(code -> new Keystroke(code, modifiers(modifiers)));
    }

    /**
     * A wheel or trackpad scroll, in logical pixels. JWM counts up as positive; lotus counts toward the end
     * (down) as positive. macOS has already applied the user's "natural scrolling" choice.
     */
    static Interaction.Wheel wheel(EventMouseScroll e, float scale) {
        return new Interaction.Wheel(Point.of(e._x / scale, e._y / scale), -e._deltaX / scale, -e._deltaY / scale);
    }

    static EnumSet<Modifier> modifiers(int mask) {
        var out = EnumSet.noneOf(Modifier.class);
        if ((mask & KeyModifier.SHIFT._mask) != 0) {
            out.add(Modifier.SHIFT);
        }
        if ((mask & KeyModifier.CONTROL._mask) != 0) {
            out.add(Modifier.CONTROL);
        }
        if ((mask & (KeyModifier.ALT._mask | KeyModifier.MAC_OPTION._mask)) != 0) {
            out.add(Modifier.ALT);
        }
        if ((mask & (KeyModifier.MAC_COMMAND._mask | KeyModifier.WIN_LOGO._mask | KeyModifier.LINUX_SUPER._mask
                | KeyModifier.LINUX_META._mask)) != 0) {
            out.add(Modifier.META);
        }
        return out;
    }

    static Optional<KeyCode> code(Key key) {
        var name = key.name();
        if (name.length() == 1 && name.charAt(0) >= 'A' && name.charAt(0) <= 'Z') {
            return Optional.of(KeyCode.valueOf(name));
        }
        if (name.startsWith("DIGIT") || (name.startsWith("F") && name.length() <= 3 && name.substring(1).chars()
                .allMatch(Character::isDigit) && Integer.parseInt(name.substring(1)) <= 12)) {
            return Optional.of(KeyCode.valueOf(name));
        }
        return Optional.ofNullable(switch (key) {
            case ENTER -> KeyCode.ENTER;
            case ESCAPE -> KeyCode.ESCAPE;
            case TAB -> KeyCode.TAB;
            case BACKSPACE -> KeyCode.BACKSPACE;
            case DELETE -> KeyCode.DELETE;
            case SPACE -> KeyCode.SPACE;
            case LEFT -> KeyCode.LEFT;
            case RIGHT -> KeyCode.RIGHT;
            case UP -> KeyCode.UP;
            case DOWN -> KeyCode.DOWN;
            case HOME -> KeyCode.HOME;
            case END -> KeyCode.END;
            case PAGE_UP -> KeyCode.PAGE_UP;
            case PAGE_DOWN -> KeyCode.PAGE_DOWN;
            case INSERT -> KeyCode.INSERT;
            case MINUS -> KeyCode.MINUS;
            case EQUALS -> KeyCode.EQUAL;
            case COMMA -> KeyCode.COMMA;
            case PERIOD -> KeyCode.PERIOD;
            case SLASH -> KeyCode.SLASH;
            case SEMICOLON -> KeyCode.SEMICOLON;
            case QUOTE -> KeyCode.QUOTE;
            case BACK_QUOTE -> KeyCode.BACKQUOTE;
            case OPEN_BRACKET -> KeyCode.BRACKET_LEFT;
            case CLOSE_BRACKET -> KeyCode.BRACKET_RIGHT;
            case BACK_SLASH -> KeyCode.BACKSLASH;
            default -> null;
        });
    }
}
