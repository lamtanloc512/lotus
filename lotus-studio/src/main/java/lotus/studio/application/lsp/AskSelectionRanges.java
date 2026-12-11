package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/**
 * For each place of {@code at} in {@code file}, the ranges around it from the innermost out, as
 * its server says. Value type.
 */
public record AskSelectionRanges(Path file, List<Lsp.Pos> at)
    implements Request<List<List<Lsp.Span>>> {
  public AskSelectionRanges {
    Objects.requireNonNull(file, "file");
    at = List.copyOf(at);
  }
}
