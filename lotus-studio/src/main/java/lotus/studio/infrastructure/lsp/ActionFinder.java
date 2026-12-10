package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.FindActions;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link FindActions}: the quick fixes and refactorings the server offers, quick fixes
 * first.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class ActionFinder implements Performer<FindActions> {

  private final LanguagePort port;

  @Inject
  public ActionFinder(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<FindActions> performs() {
    return FindActions.class;
  }

  @Override
  public List<Lsp.Action> perform(FindActions request) throws Exception {
    return Lsp.quickFixesFirst(
        port.codeActions(request.file(), request.span(), request.problems()));
  }
}
