package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.files.OpenTerminal;

/**
 * Opens the system's terminal in a folder. Performs {@link OpenTerminal}.
 *
 * <p>Engine (OOP shell): runs a process; holds nothing.
 */
@Singleton
public final class TerminalOpener implements Performer<OpenTerminal> {

  @Override
  public Class<OpenTerminal> performs() {
    return OpenTerminal.class;
  }

  @Override
  public Boolean perform(OpenTerminal request) throws IOException, InterruptedException {
    DesktopCommands.terminal(request.folder());
    return true;
  }
}
