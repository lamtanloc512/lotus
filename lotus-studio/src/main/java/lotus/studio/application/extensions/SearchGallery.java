package lotus.studio.application.extensions;

import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.extensions.Listing;

/**
 * Search the registry for extensions giving a colour theme that match {@code query}, most
 * downloaded first; every one for a blank query.
 */
public record SearchGallery(String query) implements Request<List<Listing>> {
  public SearchGallery {
    Objects.requireNonNull(query, "query");
  }
}
