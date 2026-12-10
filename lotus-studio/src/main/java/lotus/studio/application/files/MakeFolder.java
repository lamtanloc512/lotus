package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/** Make the folder {@code folder}, and those above it. Value type. */
public record MakeFolder(Path folder) implements Request<Path> {
  public MakeFolder {
    Objects.requireNonNull(folder, "folder");
  }
}
