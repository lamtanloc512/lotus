package lotus.studio.application.lsp;

import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Lsp;

/** The project's symbols matching {@code query}, as the running servers find them. Value type. */
public record ProjectSymbols(String query) implements Request<List<Lsp.Symbol>> {
  public ProjectSymbols {
    Objects.requireNonNull(query, "query");
  }
}
