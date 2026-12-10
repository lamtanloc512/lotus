package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** The edit that renames the symbol at {@code at} of {@code file} to {@code name}. Value type. */
public record RenameSymbol(Path file, Lsp.Pos at, String name)
    implements Request<Lsp.WorkspaceEdit> {
  public RenameSymbol {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(at, "at");
    Objects.requireNonNull(name, "name");
  }
}
