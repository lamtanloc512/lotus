package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.DocSync;
import lotus.studio.domain.lsp.MissingServer;

/**
 * Stop every language server and read their settings anew, then open {@code reopen} again; answers
 * as {@link SyncDocs} does. Value type.
 */
public record RestartServers(Optional<Path> root, List<DocSync> reopen)
    implements Request<List<MissingServer>> {
  public RestartServers {
    Objects.requireNonNull(root, "root");
    reopen = List.copyOf(reopen);
  }
}
