package lotus.studio.domain.goline;

import java.util.Objects;
import lotus.studio.domain.Message;

/** What happens in Go to Line's bar. Value types. */
public sealed interface GoLineMessage extends Message {

  /** Open the bar over the shown text file, empty. */
  record Show() implements GoLineMessage {}

  /** What is typed is now {@code text}. */
  record Typed(String text) implements GoLineMessage {
    public Typed {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Go to the place typed, and close the bar; text that names no place changes nothing. */
  record Confirm() implements GoLineMessage {}

  /** Close the bar, going nowhere. */
  record Close() implements GoLineMessage {}
}
