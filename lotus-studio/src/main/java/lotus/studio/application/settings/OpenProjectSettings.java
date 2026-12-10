package lotus.studio.application.settings;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Make the folder {@code root}'s {@code .lotuspad/settings.json} ready to open: made with a line on
 * what it is for when there is none, left as it is otherwise; answers its path. Value type.
 */
public record OpenProjectSettings(Path root) implements Request<Path> {

  /** What a new project settings file holds. */
  public static final String NEW =
      "// Settings for this project, over your own. Only the settings Lotus Studio keeps per"
          + " project apply here.\n{\n}\n";

  public OpenProjectSettings {
    Objects.requireNonNull(root, "root");
  }
}
