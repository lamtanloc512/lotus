package lotus.studio.application.settings;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Set {@code key} to {@code value} in the folder {@code root}'s {@code .lotuspad/settings.json}
 * (made when there is none), or take it out when {@code value} is blank; answers the file. Value
 * type.
 */
public record WriteProjectSetting(Path root, String key, String value) implements Request<Path> {
  public WriteProjectSetting {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(value, "value");
  }
}
