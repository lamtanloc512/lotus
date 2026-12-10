package lotus.studio.domain.search;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.api.TextRange;

/**
 * Finding text: the find bar over the shown file, the sidebar's project search, and the range the
 * editor was last asked to select. Value type.
 *
 * <p>Law: each {@link #reveal} has a token greater than every one before it.
 *
 * @param bar the find bar
 * @param project the project search
 * @param reveal the range an editor is asked to select, once
 * @param tokens how many reveals were asked so far
 */
public record Finding(FindBar bar, ProjectSearch project, Optional<Reveal> reveal, int tokens) {

  /** Nothing open, nothing asked. */
  public static final Finding NONE =
      new Finding(FindBar.CLOSED, ProjectSearch.NONE, Optional.empty(), 0);

  public Finding {
    Objects.requireNonNull(bar, "bar");
    Objects.requireNonNull(project, "project");
    Objects.requireNonNull(reveal, "reveal");
  }

  public Finding bar(FindBar b) {
    return new Finding(b, project, reveal, tokens);
  }

  public Finding project(ProjectSearch p) {
    return new Finding(bar, p, reveal, tokens);
  }

  /** No range to select: an editor made from now on opens where it would without one. */
  public Finding unrevealed() {
    return new Finding(bar, project, Optional.empty(), tokens);
  }

  /** {@code range} of {@code file} to select, with a new token. */
  public Finding reveal(Path file, TextRange range) {
    return new Finding(bar, project, Optional.of(new Reveal(file, range, tokens + 1)), tokens + 1);
  }
}
