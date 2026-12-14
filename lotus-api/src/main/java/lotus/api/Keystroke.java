package lotus.api;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;

/**
 * A key pressed with a set of modifiers. Value type: immutable and thread-safe.
 *
 * <p>Written as modifiers and the key joined by {@code -}: {@code mod-s}, {@code shift-tab}, {@code
 * ctrl-alt-delete}. {@code mod} is the platform's command key: Command on macOS, Control elsewhere,
 * so one binding fits every desktop. {@code cmd} (also {@code meta}, {@code super}, {@code win}),
 * {@code ctrl}, {@code alt} ({@code option}) and {@code shift} name modifiers exactly. Case does
 * not matter. {@link #toString()} writes the canonical form, which {@link #parse(String, Platform)}
 * reads back.
 *
 * @param key the key
 * @param modifiers the modifiers held, possibly none
 */
public record Keystroke(KeyCode key, Set<Modifier> modifiers) {

  public Keystroke {
    Objects.requireNonNull(key, "key");
    var copy = EnumSet.noneOf(Modifier.class);
    copy.addAll(modifiers); // element by element: throws on null elements
    modifiers = Collections.unmodifiableSet(copy);
  }

  /** {@code key} with {@code modifiers}. */
  public static Keystroke of(KeyCode key, Modifier... modifiers) {
    var set = EnumSet.noneOf(Modifier.class);
    for (var m : modifiers) {
      set.add(Objects.requireNonNull(m, "modifier"));
    }
    return new Keystroke(key, set);
  }

  /**
   * Reads a keystroke written for {@code platform}, where {@code mod} means {@link
   * Platform#command()}.
   *
   * @throws IllegalArgumentException if the text names no key, an unknown modifier, or a key twice
   */
  public static Keystroke parse(String text, Platform platform) {
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(platform, "platform");
    var parts = text.strip().split("-", -1);
    var mods = EnumSet.noneOf(Modifier.class);
    for (int i = 0; i < parts.length - 1; i++) {
      mods.add(
          switch (parts[i].toLowerCase(Locale.ROOT)) {
            case "mod" -> platform.command();
            case "cmd", "command", "meta", "super", "win" -> Modifier.META;
            case "ctrl", "control" -> Modifier.CONTROL;
            case "alt", "option", "opt" -> Modifier.ALT;
            case "shift" -> Modifier.SHIFT;
            default ->
                throw new IllegalArgumentException(
                    "unknown modifier \""
                        + parts[i]
                        + "\" in \""
                        + text
                        + "\"; use mod, cmd, ctrl, alt or shift");
          });
    }
    var last = parts[parts.length - 1];
    var key =
        KeyCode.ofToken(last)
            .orElseThrow(() ->
                new IllegalArgumentException(
                    "unknown key \""
                        + last
                        + "\" in \""
                        + text
                        + "\"; keys are written like a, 7, enter, tab, left, minus, f5"));
    return new Keystroke(key, mods);
  }

  /** Reads a keystroke for the platform this JVM runs on; see {@link #parse(String, Platform)}. */
  public static Keystroke parse(String text) {
    return parse(text, Platform.current());
  }

  /** {@code true} if {@code modifier} is held. */
  public boolean has(Modifier modifier) {
    return modifiers.contains(modifier);
  }

  /**
   * {@code true} if Control or Command is held: such a keystroke is a shortcut, never typed text.
   */
  public boolean isShortcut() {
    return has(Modifier.CONTROL) || has(Modifier.META);
  }

  /**
   * {@code true} if this keystroke is a shortcut on {@code platform}, never typed text: Control or
   * Command held, or Alt off macOS (ADR 0138). On macOS Option types characters ({@code ⌥C} is
   * {@code ç}); on Linux and Windows Alt types nothing, AltGr being a key of its own there (or
   * Control and Alt together on Windows).
   */
  public boolean isShortcut(Platform platform) {
    return isShortcut() || platform != Platform.MAC && has(Modifier.ALT);
  }

  /**
   * This keystroke as users see it on {@code platform}: {@code ⇧⌘K} on macOS, {@code Ctrl+Shift+K}
   * elsewhere.
   */
  public String label(Platform platform) {
    if (platform == Platform.MAC) {
      var out = new StringBuilder();
      for (var m : new Modifier[] {Modifier.CONTROL, Modifier.ALT, Modifier.SHIFT, Modifier.META}) {
        if (has(m)) {
          out.append(m.label(platform));
        }
      }
      return out.append(key.label(platform)).toString();
    }
    var out = new StringJoiner("+");
    for (var m : new Modifier[] {Modifier.CONTROL, Modifier.ALT, Modifier.SHIFT, Modifier.META}) {
      if (has(m)) {
        out.add(m.label(platform));
      }
    }
    return out.add(key.label(platform)).toString();
  }

  /** The canonical text form, such as {@code ctrl-shift-tab} or {@code cmd-k}. */
  @Override
  public String toString() {
    var out = new StringJoiner("-");
    for (var m : modifiers) { // EnumSet order: ctrl, alt, shift, cmd
      out.add(m.token());
    }
    return out.add(key.token()).toString();
  }
}
