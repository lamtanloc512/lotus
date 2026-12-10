package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** Whether the symbol at {@code at} of {@code file} can be renamed, and its span. Value type. */
public record PrepareRename(Path file, Lsp.Pos at) implements Request<Lsp.Preparation> {
  public PrepareRename {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(at, "at");
  }
}
