package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.ProjectSymbols;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link ProjectSymbols}: every running server asked.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class ProjectSymbolReader implements Performer<ProjectSymbols> {

  private final LanguagePort port;

  @Inject
  public ProjectSymbolReader(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<ProjectSymbols> performs() {
    return ProjectSymbols.class;
  }

  @Override
  public List<Lsp.Symbol> perform(ProjectSymbols request) throws Exception {
    return port.workspaceSymbols(request.query());
  }
}
