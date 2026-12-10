package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.Objects;

/**
 * One thing in a folder: a file or a folder. Value type.
 *
 * @param path where it is, absolute
 * @param folder whether it is a folder
 */
public record Entry(Path path, boolean folder) {

  public Entry {
    Objects.requireNonNull(path, "path");
  }

  /** The name shown: the last part of the path. */
  public String name() {
    var name = path.getFileName();
    return name == null ? path.toString() : name.toString();
  }
}
