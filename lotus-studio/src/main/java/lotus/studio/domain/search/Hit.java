package lotus.studio.domain.search;

import java.util.Objects;
import lotus.api.TextRange;

/**
 * A match found by a project search. Value type.
 *
 * @param range where it is in the text searched
 * @param line the line it starts on, from 1
 * @param preview the line it starts on, its indent trimmed and cut around it
 * @param from where it starts in {@code preview}
 * @param to where it ends in {@code preview} (a match over several lines shows up to its line's
 *     end)
 */
public record Hit(TextRange range, int line, String preview, int from, int to) {
  public Hit {
    Objects.requireNonNull(range, "range");
    Objects.requireNonNull(preview, "preview");
  }
}
