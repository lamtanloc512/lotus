package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/** Make the empty file {@code file}, and the folders above it; fails if it exists. Value type. */
public record MakeFile(Path file) implements Request<Path> {
  public MakeFile {
    Objects.requireNonNull(file, "file");
  }
}
