package lotus.desktop;

import io.github.humbleui.jwm.Event;
import io.github.humbleui.jwm.EventKey;
import io.github.humbleui.jwm.EventMouseButton;
import io.github.humbleui.jwm.EventMouseMove;
import io.github.humbleui.jwm.EventMouseScroll;
import io.github.humbleui.jwm.EventTextInput;
import io.github.humbleui.jwm.EventTextInputMarked;
import io.github.humbleui.jwm.EventTouchCancel;
import io.github.humbleui.jwm.EventTouchEnd;
import io.github.humbleui.jwm.EventTouchMove;
import io.github.humbleui.jwm.EventTouchStart;
import io.github.humbleui.jwm.EventWindowFocusOut;
import io.github.humbleui.jwm.Key;
import io.github.humbleui.jwm.KeyModifier;
import io.github.humbleui.jwm.MouseCursor;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cursor;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.core.Interaction;
import lotus.core.Point;

/**
 * Translates JWM's input events into lotus ones (keys and modifier masks, wheel and trackpad
 * scrolls) and lotus pointer shapes into JWM's. Pure.
 */
final class JwmInput {

  private JwmInput() {}

  /**
   * The keystroke for {@code key} held with the JWM modifier mask {@code modifiers}; none for bare
   * modifiers.
   */
  static Optional<Keystroke> keystroke(Key key, int modifiers) {
    return code(key).map(code -> new Keystroke(code, modifiers(modifiers)));
  }

  /**
   * A wheel or trackpad scroll, in logical pixels. JWM counts up as positive; lotus counts toward
   * the end (down) as positive. macOS has already applied the user's "natural scrolling" choice.
   * Stepped when JWM also says how many lines or characters it turned: a mouse wheel's notches, not
   * a trackpad's exact amounts.
   */
  static Interaction.Wheel wheel(EventMouseScroll e, float scale) {
    return new Interaction.Wheel(
        Point.of(e._x / scale, e._y / scale),
        -e._deltaX / scale,
        -e._deltaY / scale,
        e._deltaLines != 0 || e._deltaChars != 0);
  }

  /**
   * Whether {@code event} is the user acting: a key, typed text, the pointer, the wheel or a
   * finger.
   */
  static boolean isInput(Event event) {
    return switch (event) {
      case EventKey _, EventMouseMove _, EventMouseButton _, EventMouseScroll _ -> true;
      case EventTextInput _, EventTextInputMarked _ -> true;
      case EventTouchStart _, EventTouchMove _, EventTouchEnd _, EventTouchCancel _ -> true;
      default -> false;
    };
  }

  /**
   * The modifier keys held after {@code event}, if it tells: every mouse event and key event
   * carries the mask, and losing focus lets go of all (a key released elsewhere is never seen).
   * Other events say nothing.
   */
  static Optional<Set<Modifier>> held(Event event) {
    return switch (event) {
      case EventKey k -> Optional.of(held(k.getKey(), k.isPressed(), k._modifiers));
      case EventMouseMove m -> Optional.of(modifiers(m._modifiers));
      case EventMouseButton b -> Optional.of(modifiers(b._modifiers));
      case EventWindowFocusOut _ -> Optional.of(Set.of());
      default -> Optional.empty();
    };
  }

  /**
   * The modifiers held after {@code key} went down or up with the platform's mask {@code mask}: a
   * modifier key's own event counts for itself, as X11 and Windows report the mask from before the
   * event.
   */
  static Set<Modifier> held(Key key, boolean pressed, int mask) {
    var out = modifiers(mask);
    var own =
        switch (key) {
          case SHIFT -> Modifier.SHIFT;
          case CONTROL -> Modifier.CONTROL;
          case ALT, MAC_OPTION -> Modifier.ALT;
          case MAC_COMMAND, WIN_LOGO, LINUX_SUPER, LINUX_META -> Modifier.META;
          default -> null;
        };
    if (own != null) {
      if (pressed) {
        out.add(own);
      } else {
        out.remove(own);
      }
    }
    return out;
  }

  /** The system pointer for {@code cursor}. */
  static MouseCursor mouseCursor(Cursor cursor) {
    return switch (cursor) {
      case ARROW -> MouseCursor.ARROW;
      case TEXT -> MouseCursor.IBEAM;
      case HAND -> MouseCursor.POINTING_HAND;
      case RESIZE_COLUMN -> MouseCursor.RESIZE_WE;
      case RESIZE_ROW -> MouseCursor.RESIZE_NS;
      case NOT_ALLOWED -> MouseCursor.NOT_ALLOWED;
      case CROSSHAIR -> MouseCursor.CROSSHAIR;
      case WAIT -> MouseCursor.WAIT;
      case MOVE -> MouseCursor.MOVE;
    };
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
    if ((mask
            & (KeyModifier.MAC_COMMAND._mask
                | KeyModifier.WIN_LOGO._mask
                | KeyModifier.LINUX_SUPER._mask
                | KeyModifier.LINUX_META._mask))
        != 0) {
      out.add(Modifier.META);
    }
    return out;
  }

  static Optional<KeyCode> code(Key key) {
    var name = key.name();
    if (name.length() == 1 && name.charAt(0) >= 'A' && name.charAt(0) <= 'Z') {
      return Optional.of(KeyCode.valueOf(name));
    }
    if (name.startsWith("DIGIT")
        || (name.startsWith("F")
            && name.length() <= 3
            && name.substring(1).chars().allMatch(Character::isDigit)
            && Integer.parseInt(name.substring(1)) <= 12)) {
      return Optional.of(KeyCode.valueOf(name));
    }
    return Optional.ofNullable(
        switch (key) {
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
