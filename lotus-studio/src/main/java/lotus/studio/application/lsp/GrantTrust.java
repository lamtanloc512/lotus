package lotus.studio.application.lsp;

import java.util.List;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Trust;

/** Keep the texts of {@code sources} as trusted, in the app's {@code trusted.json}. Value type. */
public record GrantTrust(List<Trust.Source> sources) implements Request<Boolean> {
  public GrantTrust {
    sources = List.copyOf(sources);
  }
}
