package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The results panel under the editor: the problems the servers found, or the places a question
 * found (references, callers, callees), each grouped by file. Value type.
 *
 * @param open whether it shows
 * @param kind which of the two it shows
 * @param listing the places the last question found, if any
 * @param folded the files whose rows are folded
 */
public record Results(boolean open, Kind kind, Optional<Listing> listing, Set<Path> folded) {

  /** Closed, on the problems, nothing found yet. */
  public static final Results NONE = new Results(false, Kind.PROBLEMS, Optional.empty(), Set.of());

  public Results {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(listing, "listing");
    folded = Set.copyOf(folded);
  }

  /** What the panel shows. */
  public enum Kind {
    /** Every problem, by file. */
    PROBLEMS,
    /** The places of the last question. */
    LISTING
  }

  /**
   * The places a question found, with the line each starts on as read when it was asked.
   *
   * @param title what was asked ({@code References to name})
   * @param places the places, in the order the server gave them
   * @param lines the text of each place's first line, by file and line
   */
  public record Listing(
      String title, List<Lsp.Location> places, Map<Path, Map<Integer, String>> lines) {
    public Listing {
      Objects.requireNonNull(title, "title");
      places = List.copyOf(places);
      lines = Map.copyOf(lines);
    }
  }

  public Results open(boolean o) {
    return new Results(o, kind, listing, folded);
  }

  /** Open on {@code k}. */
  public Results showing(Kind k) {
    return new Results(true, k, listing, folded);
  }

  /** Open on {@code l}, nothing folded. */
  public Results listing(Listing l) {
    return new Results(true, Kind.LISTING, Optional.of(l), Set.of());
  }

  /** {@code file}'s rows folded if they were not, else unfolded. */
  public Results fold(Path file) {
    var f = new HashSet<>(folded);
    if (!f.remove(file)) {
      f.add(file);
    }
    return new Results(open, kind, listing, f);
  }
}
