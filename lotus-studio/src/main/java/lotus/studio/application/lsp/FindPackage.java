package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;

/**
 * Find the folder of the package {@code name} in the JDK's sources read at {@code zip}: under the
 * first of its modules that holds it. Answers it, or nothing. Value type.
 */
public record FindPackage(Path zip, String name) implements Request<Optional<Path>> {
  public FindPackage {
    Objects.requireNonNull(zip, "zip");
    Objects.requireNonNull(name, "name");
  }
}
