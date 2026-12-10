package lotus.studio.application.lsp;

import java.util.Objects;
import lotus.studio.application.Request;

/** Remove every managed version of {@code language}'s server. Value type. */
public record RemoveServer(String language) implements Request<Boolean> {
  public RemoveServer {
    Objects.requireNonNull(language, "language");
  }
}
