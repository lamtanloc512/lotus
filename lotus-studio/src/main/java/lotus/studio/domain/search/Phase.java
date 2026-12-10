package lotus.studio.domain.search;

import java.util.Objects;

/** Where a project search is. Value types. */
public sealed interface Phase {

  /** No query has run, or the query is empty. */
  record Idle() implements Phase {}

  /** Files are being read; matches are arriving. */
  record Searching() implements Phase {}

  /**
   * Every file was read.
   *
   * @param searched how many files were read as text
   * @param truncated whether it stopped at {@link ProjectSearch#LIMIT} matches
   */
  record Done(int searched, boolean truncated) implements Phase {}

  /** The query is not a pattern, or takes too long. */
  record Failed(String why) implements Phase {
    public Failed {
      Objects.requireNonNull(why, "why");
    }
  }
}
