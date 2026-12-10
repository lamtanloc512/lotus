package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.ResolveAction;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link ResolveAction}.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class ActionResolver implements Performer<ResolveAction> {

  private final LanguagePort port;

  @Inject
  public ActionResolver(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<ResolveAction> performs() {
    return ResolveAction.class;
  }

  @Override
  public Lsp.Action perform(ResolveAction request) throws Exception {
    return port.resolve(request.file(), request.action());
  }
}
