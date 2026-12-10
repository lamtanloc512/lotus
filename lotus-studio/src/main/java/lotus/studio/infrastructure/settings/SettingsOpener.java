package lotus.studio.infrastructure.settings;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.application.Performer;
import lotus.studio.application.settings.OpenSettingsFile;
import lotus.studio.infrastructure.StudioHome;

/**
 * Makes the user's {@code settings.json} ready to open: written with the settings as they are when
 * there is none, left as it is otherwise. Performs {@link OpenSettingsFile}.
 *
 * <p>Engine (OOP shell): touches the disk; safe from any thread.
 */
@Singleton
public final class SettingsOpener implements Performer<OpenSettingsFile> {

  private final StudioHome home;

  @Inject
  public SettingsOpener(StudioHome home) {
    this.home = home;
  }

  @Override
  public Class<OpenSettingsFile> performs() {
    return OpenSettingsFile.class;
  }

  @Override
  public Path perform(OpenSettingsFile request) throws IOException {
    var file = home.settings();
    Files.createDirectories(file.getParent());
    if (!Files.exists(file)) {
      Files.writeString(file, request.text());
    }
    return file;
  }
}
