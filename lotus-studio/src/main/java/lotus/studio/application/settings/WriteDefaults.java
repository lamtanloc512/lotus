package lotus.studio.application.settings;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Write every setting at its default, {@code text}, beside the user's settings, again each time;
 * answers its path. Value type.
 */
public record WriteDefaults(String text) implements Request<Path> {
  public WriteDefaults {
    Objects.requireNonNull(text, "text");
  }
}
