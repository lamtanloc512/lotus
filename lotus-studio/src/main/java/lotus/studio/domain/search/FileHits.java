package lotus.studio.domain.search;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * The matches a project search found in one file, in order. Value type.
 *
 * @param file the file
 * @param hits its matches, in order
 */
public record FileHits(Path file, List<Hit> hits) {
  public FileHits {
    Objects.requireNonNull(file, "file");
    hits = List.copyOf(hits);
  }
}
