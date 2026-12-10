package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.LatestServer;

/**
 * Performs {@link LatestServer}: the newest version {@code language}'s publisher has, asked over
 * the network.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class LatestAsker implements Performer<LatestServer> {

  private final LanguagePort port;

  @Inject
  public LatestAsker(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<LatestServer> performs() {
    return LatestServer.class;
  }

  @Override
  public String perform(LatestServer request) throws IOException {
    return port.servers().latest(request.language());
  }
}
