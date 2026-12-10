package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.References;

/**
 * Read the lines of the files of {@code hits}, an open file as {@code open} holds it, for {@code
 * query}. Value type.
 */
public record LoadPlaces(
    List<References.Hit> hits, References.Query query, Path root, Map<Path, String> open)
    implements Request<References.Loaded> {
  public LoadPlaces {
    hits = List.copyOf(hits);
    Objects.requireNonNull(query, "query");
    Objects.requireNonNull(root, "root");
    open = Map.copyOf(open);
  }
}
