package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.RemoveServer;

/**
 * Performs {@link RemoveServer}: every managed version of the language's server deleted from the
 * app's folder.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class ServerRemover implements Performer<RemoveServer> {

  private final LanguagePort port;

  @Inject
  public ServerRemover(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<RemoveServer> performs() {
    return RemoveServer.class;
  }

  @Override
  public Boolean perform(RemoveServer request) throws IOException {
    port.servers().remove(request.language());
    return true;
  }
}
