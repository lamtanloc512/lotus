package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** {@code item} of {@code file}'s list, with its documentation. Value type. */
public record ResolveCompletion(Path file, Lsp.Completion item) implements Request<Lsp.Completion> {
  public ResolveCompletion {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(item, "item");
  }
}
