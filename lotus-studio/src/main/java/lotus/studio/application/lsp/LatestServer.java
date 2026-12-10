package lotus.studio.application.lsp;

import java.util.Objects;
import lotus.studio.application.Request;

/** Ask {@code language}'s publisher for its newest version. Value type. */
public record LatestServer(String language) implements Request<String> {
  public LatestServer {
    Objects.requireNonNull(language, "language");
  }
}
