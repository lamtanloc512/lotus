package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.files.RevealPath;

/**
 * Shows a file or a folder in the system's file manager. Performs {@link RevealPath}.
 *
 * <p>Engine (OOP shell): runs a process; holds nothing.
 */
@Singleton
public final class Revealer implements Performer<RevealPath> {

  @Override
  public Class<RevealPath> performs() {
    return RevealPath.class;
  }

  @Override
  public Boolean perform(RevealPath request) throws IOException, InterruptedException {
    DesktopCommands.reveal(request.path());
    return true;
  }
}
