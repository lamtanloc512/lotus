package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.files.Jdk;

/**
 * Ask the Java server of the project at {@code root} which JDK it compiles against, and open that
 * JDK's sources as a folder: none when it names no JDK or the JDK has no {@code lib/src.zip}. Value
 * type.
 */
public record FindJdk(Path root) implements Request<Optional<Jdk>> {
  public FindJdk {
    Objects.requireNonNull(root, "root");
  }
}
