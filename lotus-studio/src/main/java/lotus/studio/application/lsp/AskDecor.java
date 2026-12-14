package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Decorations;
import lotus.studio.domain.lsp.Lsp;

/**
 * The inlay hints of {@code span} of {@code file} and the names its server classed, as its server
 * says; each asked only when its switch is on. Value type.
 *
 * @param file the file
 * @param span the stretch the hints are asked for
 * @param hints whether inlay hints are asked
 * @param tokens whether semantic tokens are asked
 */
public record AskDecor(Path file, Lsp.Span span, boolean hints, boolean tokens)
    implements Request<Decorations.Answer> {
  public AskDecor {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(span, "span");
  }
}
