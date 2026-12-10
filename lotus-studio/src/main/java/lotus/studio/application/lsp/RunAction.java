package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** Ask the server to run the command of {@code action} of {@code file}. Value type. */
public record RunAction(Path file, Lsp.Action action) implements Request<Boolean> {
  public RunAction {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(action, "action");
  }
}
