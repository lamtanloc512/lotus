package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.files.RenamePath;

/**
 * Renames a file or a whole folder, making the folders above the new name; fails when the new name
 * is taken. Performs {@link RenamePath}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing.
 */
@Singleton
public final class PathRenamer implements Performer<RenamePath> {

  @Override
  public Class<RenamePath> performs() {
    return RenamePath.class;
  }

  @Override
  public Path perform(RenamePath request) throws IOException {
    var to = request.to();
    if (to.getParent() != null) {
      Files.createDirectories(to.getParent());
    }
    return Files.move(request.from(), to);
  }
}
