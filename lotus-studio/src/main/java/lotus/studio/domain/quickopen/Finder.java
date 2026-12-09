package lotus.studio.domain.quickopen;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Go to File while it is open: the field's text, the chosen row, and what the text matched, kept so
 * the next keystroke narrows it instead of matching the whole index again. Value type.
 *
 * <p>Laws: {@code matched} is the index's files that match {@code query}, in index order; {@code
 * found} is the best {@link QuickOpen#MAX} of them, best first.
 *
 * @param typed the field's text
 * @param selected the chosen row
 * @param query {@code typed} as matched ({@link Fuzzy#query})
 * @param matched every file of the index that matches it
 * @param found the best of them, best first
 */
public record Finder(
    String typed, int selected, String query, List<FileIndex.File> matched, List<Path> found) {

  /** Open on an empty field, nothing indexed yet. */
  public static final Finder EMPTY = new Finder("", 0, "", List.of(), List.of());

  public Finder {
    Objects.requireNonNull(typed, "typed");
    Objects.requireNonNull(query, "query");
    matched = List.copyOf(matched);
    found = List.copyOf(found);
  }

  public Finder selected(int s) {
    return new Finder(typed, s, query, matched, found);
  }
}
