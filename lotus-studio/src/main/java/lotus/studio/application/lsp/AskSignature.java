package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** The signature of the call at {@code at} of {@code file}, as its server says. Value type. */
public record AskSignature(Path file, Lsp.Pos at) implements Request<Optional<Lsp.Signature>> {
  public AskSignature {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(at, "at");
  }
}
