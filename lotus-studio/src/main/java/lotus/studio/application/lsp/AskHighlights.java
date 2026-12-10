package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** The uses of the symbol at {@code at} of {@code file}, as its server says. Value type. */
public record AskHighlights(Path file, Lsp.Pos at) implements Request<List<Lsp.Span>> {
  public AskHighlights {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(at, "at");
  }
}
