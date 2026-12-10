package lotus.studio.infrastructure.files;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.files.MakeFolder;

/**
 * Makes a folder and those above it; fails when a file is in the way. Performs {@link MakeFolder}.
 *
 * <p>Engine (OOP shell): writes the disk; holds nothing.
 */
@Singleton
public final class FolderMaker implements Performer<MakeFolder> {

  @Override
  public Class<MakeFolder> performs() {
    return MakeFolder.class;
  }

  @Override
  public Path perform(MakeFolder request) throws IOException {
    return Files.createDirectories(request.folder());
  }
}
