package lotus.studio.application.settings;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Make the user's {@code settings.json} ready to open: written with {@code text} when there is
 * none; answers its path. Value type.
 */
public record OpenSettingsFile(String text) implements Request<Path> {
  public OpenSettingsFile {
    Objects.requireNonNull(text, "text");
  }
}
