package lotus.studio.application.quickopen;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Walk {@code root} for Go to File: its files, at most {@code limit}, without what {@code Ignored}
 * leaves out. Value type.
 */
public record IndexFolder(Path root, int limit) implements Request<List<Path>> {
  public IndexFolder {
    Objects.requireNonNull(root, "root");
  }
}
