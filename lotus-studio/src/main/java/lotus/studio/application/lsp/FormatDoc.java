package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/**
 * The edits that format {@code file} as its server holds it, indented {@code tabSize} wide, with
 * spaces or not. Value type.
 */
public record FormatDoc(Path file, int tabSize, boolean spaces) implements Request<List<Lsp.Edit>> {
  public FormatDoc {
    Objects.requireNonNull(file, "file");
  }
}
