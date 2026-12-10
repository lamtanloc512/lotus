package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.AskHover;

/**
 * Performs {@link AskHover}: what the file's server says of the place; nothing when no server
 * serves it.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class Hovers implements Performer<AskHover> {

  private final LanguagePort port;

  @Inject
  public Hovers(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<AskHover> performs() {
    return AskHover.class;
  }

  @Override
  public Optional<String> perform(AskHover request) throws Exception {
    return port.language(request.file()).isPresent()
        ? port.hover(request.file(), request.at())
        : Optional.empty();
  }
}
