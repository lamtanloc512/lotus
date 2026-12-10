package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.RecheckServers;
import lotus.studio.domain.lsp.MissingServer;

/**
 * Performs {@link RecheckServers}: where the servers' programs are is looked for again, then the
 * files of the languages that waited are opened with the servers found now; a file whose server
 * already ran is left as it is, and one still without a server is answered as missing.
 *
 * <p>Engine (OOP shell): runs on the command's thread; the port is thread-safe.
 */
@Singleton
public final class ServerRechecker implements Performer<RecheckServers> {

  private final LanguagePort port;
  private final DocSyncer docs;

  @Inject
  public ServerRechecker(LanguagePort port, DocSyncer docs) {
    this.port = port;
    this.docs = docs;
  }

  @Override
  public Class<RecheckServers> performs() {
    return RecheckServers.class;
  }

  @Override
  public List<MissingServer> perform(RecheckServers request) throws Exception {
    port.rescan();
    var waiting = request.waiting();
    var opens =
        request.reopen().stream()
            .filter(u -> port.language(u.file()).map(waiting::contains).orElse(true))
            .toList();
    return docs.tell(request.root(), opens);
  }
}
