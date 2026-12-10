package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.LinkedHashMap;
import lotus.api.Platform;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.ScanServers;
import lotus.studio.domain.lsp.ServerInventory;

/**
 * Performs {@link ScanServers}: what the {@link ServerManager} finds, each language named as its
 * publisher names its server, with its licence and the line that installs it by hand on this
 * platform. Quick: reads folders and the configuration, no network.
 *
 * <p>Engine (OOP shell).
 */
@Singleton
public final class InventoryScanner implements Performer<ScanServers> {

  private final LanguagePort port;

  @Inject
  public InventoryScanner(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<ScanServers> performs() {
    return ScanServers.class;
  }

  @Override
  public ServerInventory perform(ScanServers request) {
    return inventory(port.servers().scan(), Platform.current());
  }

  /** {@code found} as the window shows it, the install lines those of {@code platform}. */
  static ServerInventory inventory(ServerManager.Inventory found, Platform platform) {
    var out = new LinkedHashMap<String, ServerInventory.Entry>();
    for (var e : found.entries().entrySet()) {
      var id = e.getKey();
      var x = e.getValue();
      var spec = LspClients.SPECS.stream().filter(s -> s.id().equals(id)).findFirst();
      var source = ServerSources.of(id);
      var program = spec.map(s -> s.commands().getFirst().getFirst()).orElse(id);
      out.put(
          id,
          new ServerInventory.Entry(
              x.onPath(),
              x.managed(),
              x.source(),
              x.can(),
              x.builtIn(),
              source.map(ServerSources.Source::name).orElse(program),
              source.map(s -> s.license() + (s.note().isEmpty() ? "" : ". " + s.note())).orElse(""),
              spec.flatMap(s -> s.install(platform))));
    }
    return new ServerInventory(out, found.autoInstall());
  }
}
