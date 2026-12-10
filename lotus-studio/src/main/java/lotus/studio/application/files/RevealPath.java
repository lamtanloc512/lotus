package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/** Show {@code path} in the system's file manager. Value type. */
public record RevealPath(Path path) implements Request<Boolean> {
  public RevealPath {
    Objects.requireNonNull(path, "path");
  }
}
