package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** What the thing at {@code at} of {@code file} is, as Markdown; empty when nothing. Value type. */
public record AskHover(Path file, Lsp.Pos at) implements Request<Optional<String>> {
  public AskHover {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(at, "at");
  }
}
