package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.References;

/**
 * Ask the servers {@code query} (references, incoming or outgoing calls), then read the lines of
 * the files of the places, an open file as {@code open} holds it. Value type.
 */
public record AskPlaces(References.Query query, Path root, Map<Path, String> open)
    implements Request<References.Loaded> {
  public AskPlaces {
    Objects.requireNonNull(query, "query");
    Objects.requireNonNull(root, "root");
    open = Map.copyOf(open);
  }
}
