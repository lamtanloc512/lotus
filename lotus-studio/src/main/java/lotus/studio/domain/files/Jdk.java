package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * The JDK the open folder's Java server compiles against, as External Libraries shows it: the root
 * of its {@code lib/src.zip} read as a folder, and its name. Value type.
 *
 * @param zip the root of the sources, a path of the archive's file system
 * @param label how the panel names it: {@code JDK 25.0.4}
 */
public record Jdk(Path zip, String label) {

  public Jdk {
    Objects.requireNonNull(zip, "zip");
    Objects.requireNonNull(label, "label");
  }

  /**
   * What is known of the JDK: not asked yet, asked, or the answer. A failure to ask is not asked
   * yet, so the next ready server asks again. Value types.
   */
  public sealed interface Known {

    /** The JDK, when found. */
    default Optional<Jdk> found() {
      return this instanceof Found(var j) ? Optional.of(j) : Optional.empty();
    }

    /** Not asked yet. */
    record Unknown() implements Known {}

    /** Asked; the answer is on its way. */
    record Asking() implements Known {}

    /** Its sources. */
    record Found(Jdk jdk) implements Known {
      public Found {
        Objects.requireNonNull(jdk, "jdk");
      }
    }

    /** The server named no JDK with sources. */
    record None() implements Known {}
  }

  /** Not asked yet. */
  public static final Known UNKNOWN = new Known.Unknown();

  /** Whether {@code path} is in this JDK's sources. */
  public boolean holds(Path path) {
    return path.getFileSystem() == zip.getFileSystem();
  }
}
