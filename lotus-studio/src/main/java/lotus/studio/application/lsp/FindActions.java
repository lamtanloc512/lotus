package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/**
 * What the server offers to do over {@code span} of {@code file}, about {@code problems} there.
 * Value type.
 */
public record FindActions(Path file, Lsp.Span span, List<Lsp.Diagnostic> problems)
    implements Request<List<Lsp.Action>> {
  public FindActions {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(span, "span");
    problems = List.copyOf(problems);
  }
}
