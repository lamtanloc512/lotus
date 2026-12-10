package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.ChooseServer;

/**
 * Performs {@link ChooseServer}: the choice written to the user's {@code servers.json}, which is
 * refused when it cannot be read whole.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class SourceChooser implements Performer<ChooseServer> {

  private final LanguagePort port;

  @Inject
  public SourceChooser(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<ChooseServer> performs() {
    return ChooseServer.class;
  }

  @Override
  public Boolean perform(ChooseServer request) throws IOException {
    port.servers().choose(request.language(), request.source());
    return true;
  }
}
