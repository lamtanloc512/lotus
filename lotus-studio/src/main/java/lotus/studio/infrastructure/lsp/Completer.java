package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.Complete;
import lotus.studio.domain.lsp.Lsp;

/**
 * Performs {@link Complete}: what the file's server offers at the place; nothing when no server
 * serves it.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class Completer implements Performer<Complete> {

  private final LanguagePort port;

  @Inject
  public Completer(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<Complete> performs() {
    return Complete.class;
  }

  @Override
  public List<Lsp.Completion> perform(Complete request) throws Exception {
    return port.language(request.file()).isPresent()
        ? port.complete(request.file(), request.at())
        : List.of();
  }
}
