package lotus.studio.domain.lsp;

import java.util.Objects;
import java.util.Optional;

/**
 * A language the app has a server for but finds none installed, for a file just opened in it. Value
 * type.
 *
 * @param language the protocol's language id ({@code "python"})
 * @param server the server's program the app would start first ({@code "pyright-langserver"})
 * @param install a command line for the user's shell that installs it, when there is one for this
 *     platform
 * @param managed whether the app can fetch and keep the server itself
 * @param auto whether it should fetch it now without asking
 */
public record MissingServer(
    String language, String server, Optional<String> install, boolean managed, boolean auto) {
  public MissingServer {
    Objects.requireNonNull(language, "language");
    Objects.requireNonNull(server, "server");
    Objects.requireNonNull(install, "install");
  }
}
