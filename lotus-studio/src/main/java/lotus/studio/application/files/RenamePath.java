package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/** Rename {@code from} to {@code to}, a file or a whole folder; fails if {@code to} exists. */
public record RenamePath(Path from, Path to) implements Request<Path> {
  public RenamePath {
    Objects.requireNonNull(from, "from");
    Objects.requireNonNull(to, "to");
  }
}
