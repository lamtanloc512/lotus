package lotus.studio.infrastructure.lsp;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.InstallServer;
import lotus.studio.domain.Message;
import lotus.studio.domain.lsp.Managed;
import lotus.studio.domain.lsp.ServersMessage;

/**
 * Performs {@link InstallServer}: the server fetched from its publisher into the app's {@code
 * servers} folder, its sum checked before anything is unpacked, a version that was installed kept
 * usable until the new one is whole. How far it is goes to the window as {@link
 * ServersMessage.Advanced}, fired into the {@code Inbox} only when the stage or the percent
 * changes, so a large download sends at most a few hundred.
 *
 * <p>Engine (OOP shell): runs on the command's thread, which the download blocks.
 */
@Singleton
public final class ServerInstaller implements Performer<InstallServer> {

  private final LanguagePort port;
  private final Event<Message> events;

  @Inject
  public ServerInstaller(LanguagePort port, Event<Message> events) {
    this.port = port;
    this.events = events;
  }

  @Override
  public Class<InstallServer> performs() {
    return InstallServer.class;
  }

  @Override
  public ServersMessage.Made perform(InstallServer request) throws IOException {
    var language = request.language();
    var name = ServerSources.of(language).map(ServerSources.Source::name).orElse(language);
    var last = new Managed.Progress[1];
    var version =
        port.servers()
            .install(
                language,
                p -> {
                  var before = last[0];
                  if (before == null
                      || before.phase() != p.phase()
                      || before.percent() != p.percent()) {
                    last[0] = p;
                    events.fire(new ServersMessage.Advanced(language, name, p));
                  }
                });
    return new ServersMessage.Made(name, version);
  }
}
