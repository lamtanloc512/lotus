package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.files.MakeFile;

/**
 * Makes an empty file and the folders above it; fails when something is there. Performs {@link
 * MakeFile}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing.
 */
@Singleton
public final class FileMaker implements Performer<MakeFile> {

  @Override
  public Class<MakeFile> performs() {
    return MakeFile.class;
  }

  @Override
  public Path perform(MakeFile request) throws IOException {
    var file = request.file();
    if (file.getParent() != null) {
      Files.createDirectories(file.getParent());
    }
    return Files.createFile(file);
  }
}
