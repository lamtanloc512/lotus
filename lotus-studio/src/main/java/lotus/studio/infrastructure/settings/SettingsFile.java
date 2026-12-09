package lotus.studio.infrastructure.settings;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.Properties;
import lotus.studio.application.Performer;
import lotus.studio.application.theme.SaveSettings;
import lotus.studio.domain.settings.Settings;

/**
 * The settings file, {@code settings.properties} in Lotus Studio's folder: read at launch ({@link
 * #load}), written for {@link SaveSettings}.
 *
 * <p>Engine (OOP shell): touches the disk; safe from any thread, the last write wins.
 */
public final class SettingsFile implements Performer<SaveSettings> {

  private final Path file;

  public SettingsFile(Path file) {
    this.file = Objects.requireNonNull(file, "file");
  }

  @Override
  public Class<SaveSettings> performs() {
    return SaveSettings.class;
  }

  @Override
  public Settings perform(SaveSettings request) throws IOException {
    Files.createDirectories(file.getParent());
    var temp = file.resolveSibling(file.getFileName() + ".tmp");
    Files.writeString(temp, request.settings().print());
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    return request.settings();
  }

  /** The settings in the file; the defaults when there is none or it cannot be read. */
  public Settings load() {
    try {
      var p = new Properties();
      p.load(new StringReader(Files.readString(file)));
      return Settings.parse(p);
    } catch (IOException e) {
      return Settings.DEFAULT;
    }
  }
}
