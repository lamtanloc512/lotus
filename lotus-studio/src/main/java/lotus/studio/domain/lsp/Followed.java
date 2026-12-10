package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Where a command-clicked import path leads: its definition, else the address the server's document
 * links give the path, else the file it names that is not on the disk. Value type.
 *
 * @param places the definition, when the server gave one
 * @param link the address a document link gives the path, when there is no definition
 * @param missing the file the path names that is not on the disk (built output not built yet)
 */
public record Followed(List<Lsp.Location> places, Optional<String> link, Optional<Path> missing) {
  public Followed {
    places = List.copyOf(places);
    Objects.requireNonNull(link, "link");
    Objects.requireNonNull(missing, "missing");
  }

  /** Nowhere to go. */
  public static final Followed NOWHERE =
      new Followed(List.of(), Optional.empty(), Optional.empty());
}
