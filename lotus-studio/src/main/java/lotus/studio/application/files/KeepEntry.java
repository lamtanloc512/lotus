package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Keep {@code entry}, a file of an archive read as a folder, on the disk as a read-only copy to
 * open in a tab (ADR 0100): the source the Java server of {@code root} gives for the type it holds,
 * else, for a library's jar, the entry as it is. A file of the JDK's sources ({@code jdk}) whose
 * type the server does not know fails. Value type.
 */
public record KeepEntry(Path root, Path entry, boolean jdk) implements Request<Path> {
  public KeepEntry {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(entry, "entry");
  }
}
