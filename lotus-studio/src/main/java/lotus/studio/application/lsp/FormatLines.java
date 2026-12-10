package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/**
 * The edits that format {@code range} of {@code file} ({@code textDocument/rangeFormatting}), with
 * {@code tabSize} columns to a level, in spaces when {@code spaces}. Value type.
 */
public record FormatLines(Path file, Lsp.Span range, int tabSize, boolean spaces)
    implements Request<List<Lsp.Edit>> {
  public FormatLines {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(range, "range");
  }
}
