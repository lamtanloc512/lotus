package lotus.studio.application.toasts;

import java.util.Optional;
import lotus.api.Access;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.toasts.Toasts;
import lotus.studio.domain.toasts.ToastsMessage;

/**
 * How a handler shows a notification: the state with it shown, said to screen readers (an error at
 * once, the rest when the reader has finished), and the timer that hides it when its tone goes by
 * itself. A pinned one's updates in place say nothing. Pure.
 */
public final class Notify {

  private Notify() {}

  /** {@code s} showing a new notification, said, and hidden after its tone's time. */
  public static Next<Studio, Message> show(
      Studio s, Kit.Tone tone, String title, String message, Optional<Toasts.Action> action) {
    var t = s.toasts();
    int id = t.next();
    return Next.of(s.toasts(t.show(tone, title, message, action)), said(tone, title, message, id));
  }

  /** {@link #show} without a button. */
  public static Next<Studio, Message> show(Studio s, Kit.Tone tone, String title, String message) {
    return show(s, tone, title, message, Optional.empty());
  }

  /**
   * {@code s} showing a notification that stays until {@link #replace} changes it or the user
   * closes it, said once; its id is {@code s.toasts().next()} as {@code s} was.
   */
  public static Next<Studio, Message> pin(Studio s, Kit.Tone tone, String title, String message) {
    return Next.of(s.toasts(s.toasts().pin(tone, title, message)), announce(tone, title, message));
  }

  /**
   * Notification {@code id} with a new tone, text and button, in its place. While {@code pinned} it
   * stays and says nothing; otherwise it is said and hides as any does. When the user closed it
   * meanwhile, a pinned update does nothing and a final one shows as a new notification.
   */
  public static Next<Studio, Message> replace(
      Studio s,
      int id,
      Kit.Tone tone,
      String title,
      String message,
      Optional<Toasts.Action> action,
      boolean pinned) {
    if (!s.toasts().showing(id)) {
      return pinned ? Next.of(s) : show(s, tone, title, message, action);
    }
    var next = s.toasts(s.toasts().replace(id, tone, title, message, action));
    return pinned ? Next.of(next) : Next.of(next, said(tone, title, message, id));
  }

  /** {@code next} with a notification shown too. */
  public static Next<Studio, Message> also(
      Next<Studio, Message> next, Kit.Tone tone, String title, String message) {
    var shown = show(next.state(), tone, title, message);
    return Next.of(shown.state(), next.cmd().combine(shown.cmd()));
  }

  private static Cmd<Message> said(Kit.Tone tone, String title, String message, int id) {
    var say = announce(tone, title, message);
    return Toasts.stays(tone)
        .map(d -> say.combine(Cmd.<Message>after(d, new ToastsMessage.Close(id))))
        .orElse(say);
  }

  /**
   * What a screen reader says of a notification: its title, then its message; nothing when both are
   * blank.
   */
  static Cmd<Message> announce(Kit.Tone tone, String title, String message) {
    var head = title.strip();
    var more = message.strip();
    var text =
        head.isEmpty()
            ? more
            : more.isEmpty()
                ? head
                : head + (".:!?".indexOf(head.charAt(head.length() - 1)) >= 0 ? " " : ". ") + more;
    if (text.isEmpty()) {
      return Cmd.none();
    }
    return Cmd.announce(
        text, tone == Kit.Tone.ERROR ? Access.Politeness.ASSERTIVE : Access.Politeness.POLITE);
  }
}
