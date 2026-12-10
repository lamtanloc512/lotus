package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** {@code action} of {@code file}, with the edit it makes filled in. Value type. */
public record ResolveAction(Path file, Lsp.Action action) implements Request<Lsp.Action> {
  public ResolveAction {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(action, "action");
  }
}
