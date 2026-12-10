package lotus.studio.application.terminal;

import java.util.Objects;
import lotus.studio.application.Request;

/** Write {@code text}, as UTF-8, to tab {@code id}'s program. Answers {@code true}. Value type. */
public record WriteTerminal(int id, String text) implements Request<Boolean> {
  public WriteTerminal {
    Objects.requireNonNull(text, "text");
  }
}
