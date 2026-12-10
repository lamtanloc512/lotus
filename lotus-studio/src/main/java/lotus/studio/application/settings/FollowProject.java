package lotus.studio.application.settings;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;

/**
 * Read the settings file of the folder {@code root} and follow it from now on, the folder followed
 * before let go; empty: no folder, nothing to follow. Answers the file's text, {@code ""} when
 * there is none. A later change to the file comes as a {@code SettingsMessage.ProjectRead}. Value
 * type.
 */
public record FollowProject(Optional<Path> root) implements Request<String> {
  public FollowProject {
    Objects.requireNonNull(root, "root");
  }
}
