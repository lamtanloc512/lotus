package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import lotus.studio.application.Performer;
import lotus.studio.application.files.DeletePath;

/**
 * Deletes a file, or a folder and everything in it, for good: not to the Trash. Performs {@link
 * DeletePath}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing.
 */
@Singleton
public final class PathDeleter implements Performer<DeletePath> {

  @Override
  public Class<DeletePath> performs() {
    return DeletePath.class;
  }

  @Override
  public Path perform(DeletePath request) throws IOException {
    var path = request.path();
    try (var walk = Files.walk(path)) {
      for (var p : walk.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(p);
      }
    }
    return path;
  }
}
