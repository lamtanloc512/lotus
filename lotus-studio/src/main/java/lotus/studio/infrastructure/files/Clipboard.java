package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.files.CopyText;

/**
 * Puts text on the system's clipboard. Performs {@link CopyText}.
 *
 * <p>Engine (OOP shell): runs a process; holds nothing.
 */
@Singleton
public final class Clipboard implements Performer<CopyText> {

  @Override
  public Class<CopyText> performs() {
    return CopyText.class;
  }

  @Override
  public Boolean perform(CopyText request) throws IOException, InterruptedException {
    DesktopCommands.copy(request.text());
    return true;
  }
}
