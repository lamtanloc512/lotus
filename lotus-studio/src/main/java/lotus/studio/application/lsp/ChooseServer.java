package lotus.studio.application.lsp;

import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.ServerConfig;

/**
 * Choose where {@code language}'s server comes from, in the user's {@code servers.json}. Value
 * type.
 */
public record ChooseServer(String language, ServerConfig.Source source)
    implements Request<Boolean> {
  public ChooseServer {
    Objects.requireNonNull(language, "language");
    Objects.requireNonNull(source, "source");
  }
}
