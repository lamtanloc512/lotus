package lotus.studio.application.markdown;

import java.util.Objects;
import lotus.studio.application.Request;

/** Open {@code address}, an {@code http} or {@code https} page, in the system's browser. */
public record Browse(String address) implements Request<Boolean> {
  public Browse {
    Objects.requireNonNull(address, "address");
  }
}
