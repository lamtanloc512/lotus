package lotus.studio.infrastructure.settings;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.settings.OpenProjectSettings;

/**
 * Makes a folder's {@code .lotuspad/settings.json} ready to open: made with a line on what it is
 * for when there is none, left as it is otherwise. Performs {@link OpenProjectSettings}.
 *
 * <p>Engine (OOP shell): touches the disk; safe from any thread.
 */
@Singleton
public final class ProjectSettingsOpener implements Performer<OpenProjectSettings> {

  @Override
  public Class<OpenProjectSettings> performs() {
    return OpenProjectSettings.class;
  }

  @Override
  public Path perform(OpenProjectSettings request) throws IOException {
    var file = ProjectSettingsFile.file(request.root());
    Files.createDirectories(file.getParent());
    if (!Files.exists(file)) {
      Files.writeString(file, OpenProjectSettings.NEW);
    }
    return file;
  }
}
