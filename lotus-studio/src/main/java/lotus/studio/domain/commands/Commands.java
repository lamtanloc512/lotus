package lotus.studio.domain.commands;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lotus.api.Keystroke;
import lotus.api.Platform;

/**
 * The key map and the palette: the platform whose keys apply, the user's keys and the key map they
 * make over the defaults, the strokes of a sequence typed so far, the palette while open, and the
 * commands run from it lately. Value type.
 *
 * <p>Laws: {@code keymap} is {@code StudioCommands.keys(platform).then(user.keys())} when made by
 * {@link #initial} and {@link #user}; {@code recent} has no repeats and at most {@link #RECENT},
 * the most recent first.
 *
 * @param platform whose keys apply and how they are written
 * @param user the user's key map
 * @param keymap the defaults with the user's keys over them
 * @param waiting the strokes of a sequence typed so far, empty when none waits
 * @param palette the palette, while it is open
 * @param recent the commands run from the palette, the most recent first
 */
public record Commands(
    Platform platform,
    UserKeys user,
    Keymap keymap,
    List<Keystroke> waiting,
    Optional<Palette> palette,
    List<Command.Id> recent) {

  /** How many recently run commands an empty field puts first. */
  public static final int RECENT = 5;

  public Commands {
    Objects.requireNonNull(platform, "platform");
    Objects.requireNonNull(user, "user");
    Objects.requireNonNull(keymap, "keymap");
    waiting = List.copyOf(waiting);
    Objects.requireNonNull(palette, "palette");
    recent = List.copyOf(recent);
  }

  /** The defaults of {@code platform}, nothing waiting, the palette closed. */
  public static Commands initial(Platform platform) {
    return new Commands(
        platform,
        UserKeys.NONE,
        StudioCommands.keys(platform),
        List.of(),
        Optional.empty(),
        List.of());
  }

  /** With the user's keys {@code u}, laid over the defaults. */
  public Commands user(UserKeys u) {
    return new Commands(
        platform, u, StudioCommands.keys(platform).then(u.keys()), waiting, palette, recent);
  }

  public Commands waiting(List<Keystroke> w) {
    return new Commands(platform, user, keymap, w, palette, recent);
  }

  public Commands palette(Optional<Palette> p) {
    return new Commands(platform, user, keymap, waiting, p, recent);
  }

  /** Closed, with {@code id} the most recent command run: at most {@link #RECENT} are kept. */
  public Commands ran(Command.Id id) {
    var list = new ArrayList<Command.Id>();
    list.add(id);
    recent.stream().filter(r -> !r.equals(id)).limit(RECENT - 1).forEach(list::add);
    return new Commands(platform, user, keymap, waiting, Optional.empty(), list);
  }

  /** What the window shows while a sequence waits, such as {@code ⌘K …}; empty when none does. */
  public Optional<String> waitingLabel() {
    return waiting.isEmpty()
        ? Optional.empty()
        : Optional.of(
            waiting.stream().map(k -> k.label(platform)).collect(Collectors.joining(" ")) + " …");
  }
}
