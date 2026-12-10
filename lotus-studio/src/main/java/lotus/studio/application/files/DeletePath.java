package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/** Delete {@code path}, and everything in it if it is a folder, for good. Value type. */
public record DeletePath(Path path) implements Request<Path> {
  public DeletePath {
    Objects.requireNonNull(path, "path");
  }
}
