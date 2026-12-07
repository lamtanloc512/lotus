package lotus.pad;

import java.util.Objects;
import java.util.Optional;
import lotus.api.Next;
import lotus.api.Node;
import lotus.kit.Kit;

/**
 * What Lotuspad asks before an action that is hard to undo (delete, discard, force push): an alert
 * over everything, dialogs included, which the user answers before going on. A notice that only
 * tells is a {@link Toasts toast}. Values and pure functions; the open alert is kept in {@link
 * Toasts.State#alert}.
 *
 * <p>Laws ({@code AlertsLawsTest}): confirming closes the alert and sends its action once;
 * cancelling closes it and sends nothing; with no alert open, neither does anything; a new alert
 * takes the place of the one open.
 */
final class Alerts {

  private Alerts() {}

  /**
   * An alert.
   *
   * @param title the question, naming what goes ({@code Delete notes.txt?})
   * @param message what goes, what stays and whether it can come back, or {@code ""}
   * @param confirm the label of the button that does it ({@code Delete})
   * @param action what that button sends
   */
  record Alert(String title, String message, String confirm, Pad.Msg action) {
    Alert {
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(message, "message");
      Objects.requireNonNull(confirm, "confirm");
      Objects.requireNonNull(action, "action");
    }
  }

  /** Messages of the alert. */
  sealed interface Msg extends Pad.Msg permits Ask, Confirm, Cancel {}

  /** Show {@code alert}, in the place of any open. */
  record Ask(Alert alert) implements Msg {}

  /** The alert's button was pressed: it closes and its action is sent. */
  record Confirm() implements Msg {}

  /** Cancel, Escape or the dimmed page: the alert closes and nothing is done. */
  record Cancel() implements Msg {}

  /** {@code m} asking {@code alert}. */
  static Next<Pad.Model, Pad.Msg> ask(Pad.Model m, Alert alert) {
    return Next.of(m.toasts(m.toasts().alert(Optional.of(alert))));
  }

  /**
   * {@code m} asking before {@code action}: {@code title}, {@code message}, and a button {@code
   * confirm}.
   */
  static Next<Pad.Model, Pad.Msg> ask(
      Pad.Model m, String title, String message, String confirm, Pad.Msg action) {
    return ask(m, new Alert(title, message, confirm, action));
  }

  /**
   * The model after {@code msg}, and the action a confirmed alert sends, which the caller runs
   * through the whole update.
   */
  static Answered answer(Pad.Model m, Msg msg) {
    var open = m.toasts().alert();
    return switch (msg) {
      case Ask(var alert) ->
          new Answered(m.toasts(m.toasts().alert(Optional.of(alert))), Optional.empty());
      case Confirm() ->
          open.isEmpty()
              ? new Answered(m, Optional.empty())
              : new Answered(
                  m.toasts(m.toasts().alert(Optional.empty())), Optional.of(open.get().action()));
      case Cancel() ->
          open.isEmpty()
              ? new Answered(m, Optional.empty())
              : new Answered(m.toasts(m.toasts().alert(Optional.empty())), Optional.empty());
    };
  }

  /** What {@link #answer} gives: the model, and the action to run, if any. */
  record Answered(Pad.Model model, Optional<Pad.Msg> run) {}

  /** The open alert, as a layer over everything, dialogs included. */
  static Optional<Node<Pad.Msg>> layer(Pad.Model m, Kit<Pad.Msg> k) {
    return m.toasts()
        .alert()
        .map(a ->
            k.alert(
                a.title(),
                a.message(),
                a.confirm(),
                Kit.Variant.DESTRUCTIVE,
                new Confirm(),
                new Cancel()));
  }
}
