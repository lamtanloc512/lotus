package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.DocSync;
import lotus.studio.domain.lsp.MissingServer;

/**
 * Look on the disk again for the servers' programs, then give {@code reopen}'s files to their
 * servers, those of the languages {@code waiting} for one only; answers what is still missing.
 * Value type.
 */
public record RecheckServers(Optional<Path> root, List<DocSync> reopen, Set<String> waiting)
    implements Request<List<MissingServer>> {
  public RecheckServers {
    Objects.requireNonNull(root, "root");
    reopen = List.copyOf(reopen);
    waiting = Set.copyOf(waiting);
  }
}
