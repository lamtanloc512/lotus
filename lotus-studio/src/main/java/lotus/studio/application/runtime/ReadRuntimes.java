package lotus.studio.application.runtime;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;
import lotus.studio.application.Request;
import lotus.studio.domain.files.Runtimes;

/**
 * Find the JDKs on this machine and read the Java release the build files in {@code builds} (the
 * folder {@code root} and its modules) require, with {@code chosen}, the project's {@code
 * java.home}, resolved to the JDK it names (ADR 0132). Value type.
 */
public record ReadRuntimes(Path root, Set<Path> builds, String chosen)
    implements Request<Runtimes> {
  public ReadRuntimes {
    Objects.requireNonNull(root, "root");
    builds = Set.copyOf(builds);
    Objects.requireNonNull(chosen, "chosen");
  }
}
