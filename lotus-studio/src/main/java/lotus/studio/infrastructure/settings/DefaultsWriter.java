package lotus.studio.infrastructure.settings;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import lotus.studio.application.Performer;
import lotus.studio.application.settings.WriteDefaults;
import lotus.studio.infrastructure.StudioHome;

/**
 * Writes every setting at its default to {@code default-settings.json}, again each time, so it
 * reads as this version has them. Performs {@link WriteDefaults}.
 *
 * <p>Engine (OOP shell): touches the disk; safe from any thread, the last write wins.
 */
@Singleton
public final class DefaultsWriter implements Performer<WriteDefaults> {

  private final StudioHome home;

  @Inject
  public DefaultsWriter(StudioHome home) {
    this.home = home;
  }

  @Override
  public Class<WriteDefaults> performs() {
    return WriteDefaults.class;
  }

  @Override
  public Path perform(WriteDefaults request) throws IOException {
    var file = home.defaults();
    Files.createDirectories(file.getParent());
    var temp = file.resolveSibling(file.getFileName() + ".tmp");
    Files.writeString(temp, request.text());
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    return file;
  }
}
