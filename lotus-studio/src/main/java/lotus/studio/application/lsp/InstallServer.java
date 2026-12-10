package lotus.studio.application.lsp;

import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.ServersMessage;

/**
 * Fetch {@code language}'s server and install it, telling how far it is as it goes ({@link
 * ServersMessage.Advanced}); answers the server's name and the version installed. Value type.
 */
public record InstallServer(String language) implements Request<ServersMessage.Made> {
  public InstallServer {
    Objects.requireNonNull(language, "language");
  }
}
