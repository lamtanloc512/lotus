package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.RestartServers;
import lotus.studio.domain.lsp.MissingServer;

/**
 * Performs {@link RestartServers}: every server stopped and its settings read anew, then the open
 * files given to them again.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class ServerRestarter implements Performer<RestartServers> {

  private final LanguagePort port;
  private final DocSyncer docs;

  @Inject
  public ServerRestarter(LanguagePort port, DocSyncer docs) {
    this.port = port;
    this.docs = docs;
  }

  @Override
  public Class<RestartServers> performs() {
    return RestartServers.class;
  }

  @Override
  public List<MissingServer> perform(RestartServers request) throws Exception {
    port.restart();
    return docs.tell(request.root(), request.reopen());
  }
}
