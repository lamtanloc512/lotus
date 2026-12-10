package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** The symbols of {@code file}, as its server finds them, in document order. Value type. */
public record FileSymbols(Path file) implements Request<List<Lsp.Symbol>> {
  public FileSymbols {
    Objects.requireNonNull(file, "file");
  }
}
