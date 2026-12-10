package lotus.studio.infrastructure.lsp;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.lsp.SetAutoInstall;

/**
 * Performs {@link SetAutoInstall}: fetching built-in servers by themselves turned on or off in the
 * user's {@code servers.json}.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class AutoInstallSetter implements Performer<SetAutoInstall> {

  private final LanguagePort port;

  @Inject
  public AutoInstallSetter(LanguagePort port) {
    this.port = port;
  }

  @Override
  public Class<SetAutoInstall> performs() {
    return SetAutoInstall.class;
  }

  @Override
  public Boolean perform(SetAutoInstall request) throws IOException {
    port.servers().autoInstall(request.on());
    return true;
  }
}
