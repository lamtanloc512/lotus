package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.DocSync;
import lotus.studio.domain.lsp.MissingServer;

/**
 * Tell the language servers {@code updates}, in order, for documents of the folder {@code root};
 * answers the languages of the files just opened that no installed server serves. Value type.
 */
public record SyncDocs(Optional<Path> root, List<DocSync> updates)
    implements Request<List<MissingServer>> {
  public SyncDocs {
    Objects.requireNonNull(root, "root");
    updates = List.copyOf(updates);
  }
}
