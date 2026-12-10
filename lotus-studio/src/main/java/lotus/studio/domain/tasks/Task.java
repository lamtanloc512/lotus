package lotus.studio.domain.tasks;

import java.util.Objects;

/**
 * A task a project declares. Value type.
 *
 * @param name what the picker shows: {@code npm: build}, {@code mvn: verify}
 * @param source the file that declares it
 * @param line the command line the user's login shell runs
 * @param test whether it runs the tests
 */
public record Task(String name, String source, String line, boolean test) {
  public Task {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(line, "line");
  }
}
