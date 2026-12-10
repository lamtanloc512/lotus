package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** What could be typed at {@code at} of {@code file}. Value type. */
public record Complete(Path file, Lsp.Pos at) implements Request<List<Lsp.Completion>> {
  public Complete {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(at, "at");
  }
}
