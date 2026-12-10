package lotus.studio.application.extensions;

import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.extensions.Installed;
import lotus.studio.domain.extensions.Listing;

/** Download {@code listing}'s package from the registry, check it, and install it. */
public record InstallListing(Listing listing) implements Request<Installed> {
  public InstallListing {
    Objects.requireNonNull(listing, "listing");
  }
}
