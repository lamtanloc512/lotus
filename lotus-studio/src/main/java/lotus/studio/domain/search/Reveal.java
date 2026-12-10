package lotus.studio.domain.search;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.TextRange;

/**
 * A range the editor of {@code file} is asked to select and scroll to, once per {@code token}: a
 * match found, or a project search result clicked. Value type.
 *
 * @param file the file whose editor selects it
 * @param range the range to select
 * @param token a number new for each ask, so asking for the same range again selects it again
 */
public record Reveal(Path file, TextRange range, int token) {
  public Reveal {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(range, "range");
  }
}
