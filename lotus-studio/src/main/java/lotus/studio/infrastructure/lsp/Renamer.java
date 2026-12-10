package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.RenameSymbol;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link RenameSymbol}: the edit across files the server makes.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class Renamer implements Performer<RenameSymbol> {

  private final LanguagePort port;

  @Inject
  public Renamer(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<RenameSymbol> performs() {
    return RenameSymbol.class;
  }

  @Override
  public Lsp.WorkspaceEdit perform(RenameSymbol request) throws Exception {
    return port.rename(request.file(), request.at(), request.name());
  }
}
