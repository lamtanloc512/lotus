package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/** Move {@code path} to the system's Trash. Value type. */
public record TrashPath(Path path) implements Request<Path> {
  public TrashPath {
    Objects.requireNonNull(path, "path");
  }
}
