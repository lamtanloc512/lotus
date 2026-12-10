package lotus.studio.domain.quickopen;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Go to File: the open folder's index, the finder while it is open, and the files shown lately.
 * Value type.
 *
 * <p>Laws: {@code recent} has no repeats and at most {@link #RECENT}, the most recent first.
 *
 * @param index the open folder's files, once walked
 * @param finder the field and its matches, while open
 * @param recent the files whose tab was shown lately, the most recent first
 */
public record QuickOpen(Optional<FileIndex> index, Optional<Finder> finder, List<Path> recent) {

  /** The most rows the list holds; it draws a window of them that follows the chosen one. */
  public static final int MAX = 200;

  /** How many files shown lately are kept. */
  public static final int RECENT = 20;

  /** Nothing indexed, closed, nothing shown yet. */
  public static final QuickOpen NONE = new QuickOpen(Optional.empty(), Optional.empty(), List.of());

  public QuickOpen {
    Objects.requireNonNull(index, "index");
    Objects.requireNonNull(finder, "finder");
    recent = List.copyOf(recent);
  }

  public QuickOpen index(Optional<FileIndex> i) {
    return new QuickOpen(i, finder, recent);
  }

  public QuickOpen finder(Optional<Finder> f) {
    return new QuickOpen(index, f, recent);
  }

  public QuickOpen recent(List<Path> r) {
    return new QuickOpen(index, finder, r);
  }
}
