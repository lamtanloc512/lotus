package lotus.studio.application.tasks;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Read the build files at {@code root}'s top ({@code TaskRules.FILES}): each there, by name, with
 * its text when {@code TaskRules.read} says it is read, else an empty text. Value type.
 */
public record ReadBuildFiles(Path root) implements Request<Map<String, String>> {
  public ReadBuildFiles {
    Objects.requireNonNull(root, "root");
  }
}
