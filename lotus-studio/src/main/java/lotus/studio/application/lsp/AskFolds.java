package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** The lines of {@code file} that fold together, as its server says. Value type. */
public record AskFolds(Path file) implements Request<List<Lsp.Folding>> {
  public AskFolds {
    Objects.requireNonNull(file, "file");
  }
}
