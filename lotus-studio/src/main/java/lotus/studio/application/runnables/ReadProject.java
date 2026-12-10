package lotus.studio.application.runnables;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.runnables.Runnables;

/**
 * Read the build around {@code file}, looked for from its folder up to {@code root}: Maven, Gradle,
 * Cargo, Go or Node, else none. Value type.
 */
public record ReadProject(Path root, Path file) implements Request<Runnables.Project> {
  public ReadProject {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(file, "file");
  }
}
