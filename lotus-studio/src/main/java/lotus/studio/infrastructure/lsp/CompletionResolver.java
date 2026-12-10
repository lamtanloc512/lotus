package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.ResolveCompletion;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link ResolveCompletion}: the item with what the server adds when asked.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class CompletionResolver implements Performer<ResolveCompletion> {

  private final LanguagePort port;

  @Inject
  public CompletionResolver(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<ResolveCompletion> performs() {
    return ResolveCompletion.class;
  }

  @Override
  public Lsp.Completion perform(ResolveCompletion request) throws Exception {
    return port.resolve(request.file(), request.item());
  }
}
