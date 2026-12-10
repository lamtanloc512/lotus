package lotus.studio.domain.toasts;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.kit.Kit;
import lotus.studio.domain.Message;

/**
 * The notifications in the corner of the window: what went wrong, what finished, what to do next,
 * with a button when there is one. Information and success hide themselves after a few seconds,
 * warnings later, errors stay until closed. Value type; its changes are pure.
 *
 * <p>Laws ({@code ToastsLawsTest}): at most {@link #MAX} show; the same title and message shown
 * again moves to the end instead of showing twice; ids are never reused; closing an id not shown
 * changes nothing.
 *
 * @param shown the notifications shown, oldest first
 * @param next the id the next one gets
 */
public record Toasts(List<Toast> shown, int next) {

  /** At most this many show at once; older ones make room. */
  public static final int MAX = 4;

  /** None shown. */
  public static final Toasts NONE = new Toasts(List.of(), 1);

  public Toasts {
    shown = List.copyOf(shown);
  }

  /**
   * One notification. Value type.
   *
   * @param id unique for the session
   * @param tone what it is about
   * @param title what happened
   * @param message more, or {@code ""}
   * @param action a button: its label and what it sends, if any
   */
  public record Toast(
      int id, Kit.Tone tone, String title, String message, Optional<Action> action) {
    public Toast {
      Objects.requireNonNull(tone, "tone");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(message, "message");
      Objects.requireNonNull(action, "action");
    }
  }

  /** A notification's button: its label and the message a press sends. Value type. */
  public record Action(String label, Message message) {
    public Action {
      Objects.requireNonNull(label, "label");
      Objects.requireNonNull(message, "message");
    }
  }

  /** How long a notification of {@code tone} stays, if it goes by itself. */
  public static Optional<Duration> stays(Kit.Tone tone) {
    return switch (tone) {
      case INFO, SUCCESS -> Optional.of(Duration.ofSeconds(4));
      case WARNING -> Optional.of(Duration.ofSeconds(8));
      case ERROR -> Optional.empty();
    };
  }

  /**
   * With a new notification at the end, its id {@link #next}; one with the same title and message
   * leaves its place, and the oldest make room.
   */
  public Toasts show(Kit.Tone tone, String title, String message, Optional<Action> action) {
    var list = new ArrayList<Toast>();
    for (var t : shown) {
      if (!(t.title().equals(title) && t.message().equals(message))) {
        list.add(t);
      }
    }
    list.add(new Toast(next, tone, title, message, action));
    return trimmed(list, next + 1);
  }

  /**
   * With a notification at the end that stays until {@link #replace} changes it or the user closes
   * it, its id {@link #next}: for work under way.
   */
  public Toasts pin(Kit.Tone tone, String title, String message) {
    var list = new ArrayList<>(shown);
    list.add(new Toast(next, tone, title, message, Optional.empty()));
    return trimmed(list, next + 1);
  }

  /** Whether notification {@code id} shows. */
  public boolean showing(int id) {
    return shown.stream().anyMatch(t -> t.id() == id);
  }

  /** Notification {@code id} with a new tone, text and button, in its place; as is if not shown. */
  public Toasts replace(
      int id, Kit.Tone tone, String title, String message, Optional<Action> action) {
    var list = new ArrayList<Toast>();
    for (var t : shown) {
      list.add(t.id() == id ? new Toast(id, tone, title, message, action) : t);
    }
    return new Toasts(list, next);
  }

  /** Without notification {@code id}. */
  public Toasts close(int id) {
    if (!showing(id)) {
      return this;
    }
    var list = new ArrayList<>(shown);
    list.removeIf(t -> t.id() == id);
    return new Toasts(list, next);
  }

  private static Toasts trimmed(List<Toast> list, int next) {
    while (list.size() > MAX) {
      list.removeFirst();
    }
    return new Toasts(list, next);
  }
}
