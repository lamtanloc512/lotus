package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.PrepareRename;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link PrepareRename}.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class RenamePreparer implements Performer<PrepareRename> {

  private final LanguagePort port;

  @Inject
  public RenamePreparer(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<PrepareRename> performs() {
    return PrepareRename.class;
  }

  @Override
  public Lsp.Preparation perform(PrepareRename request) throws Exception {
    return port.prepareRename(request.file(), request.at());
  }
}
