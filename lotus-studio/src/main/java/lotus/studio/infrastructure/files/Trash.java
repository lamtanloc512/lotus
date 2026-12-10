package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.files.TrashPath;

/**
 * Moves a file or a folder to the system's Trash: the Finder on macOS, {@code gio trash} on Linux;
 * fails where there is none. Performs {@link TrashPath}.
 *
 * <p>Engine (OOP shell): runs a process; holds nothing.
 */
@Singleton
public final class Trash implements Performer<TrashPath> {

  @Override
  public Class<TrashPath> performs() {
    return TrashPath.class;
  }

  @Override
  public Path perform(TrashPath request) throws IOException, InterruptedException {
    DesktopCommands.trash(request.path());
    return request.path();
  }
}
