package lotus.studio.domain.toasts;

import java.util.Objects;
import lotus.studio.domain.Message;

/** What happens to the notifications. Value types. */
public sealed interface ToastsMessage extends Message {

  /** Close notification {@code id}: its close button, or its time ran out. */
  record Close(int id) implements ToastsMessage {}

  /**
   * Notification {@code id}'s button was pressed: it closes, then {@code message} is sent, so an
   * answered question leaves no button behind to press twice.
   */
  record Act(int id, Message message) implements ToastsMessage {
    public Act {
      Objects.requireNonNull(message, "message");
    }
  }
}
