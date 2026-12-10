package lotus.studio.application.files;

import java.util.Objects;
import lotus.studio.application.Request;

/** Put {@code text} on the system's clipboard. Value type. */
public record CopyText(String text) implements Request<Boolean> {
  public CopyText {
    Objects.requireNonNull(text, "text");
  }
}
