package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * What the open folder's builds ask of a Java runtime and the JDKs this machine has (ADR 0132).
 * Value type.
 *
 * @param read whether the folder has been read since it opened
 * @param jdks the JDKs found, oldest first
 * @param fallback the JDK the folder gets when its settings choose none: the login shell's {@code
 *     JAVA_HOME}, else the newest found
 * @param required the release each build folder (the root, a module) requires, by folder
 * @param chosen the project's {@code java.home} as it was when read, and the found JDK it is
 *     (through links), if any
 */
public record Runtimes(
    boolean read,
    List<Installed> jdks,
    Optional<Path> fallback,
    Map<Path, Integer> required,
    Chosen chosen) {

  /** Nothing read yet. */
  public static final Runtimes NONE =
      new Runtimes(false, List.of(), Optional.empty(), Map.of(), Chosen.NONE);

  /**
   * A {@code java.home} as written, and the home of the found JDK it names, if any.
   *
   * @param written the setting's value
   * @param home the found JDK's home it resolves to
   */
  public record Chosen(String written, Optional<Path> home) {

    /** No JDK chosen. */
    public static final Chosen NONE = new Chosen("", Optional.empty());

    public Chosen {
      Objects.requireNonNull(written, "written");
      Objects.requireNonNull(home, "home");
    }
  }

  public Runtimes {
    jdks =
        jdks.stream()
            .sorted(Comparator.comparingInt(Installed::feature).thenComparing(Installed::version))
            .toList();
    Objects.requireNonNull(fallback, "fallback");
    required = Map.copyOf(required);
    Objects.requireNonNull(chosen, "chosen");
  }

  /**
   * A JDK on this machine.
   *
   * @param home its home folder
   * @param version {@code JAVA_VERSION} of its {@code release} file
   */
  public record Installed(Path home, String version) {
    public Installed {
      Objects.requireNonNull(home, "home");
      Objects.requireNonNull(version, "version");
    }

    /** The feature release it is, 0 if unreadable. */
    public int feature() {
      return JavaVersions.feature(version).orElse(0);
    }

    /** How a menu names it: {@code JDK 25 (25.0.1)}. */
    public String label() {
      return "JDK " + feature() + " (" + version + ")";
    }
  }

  /** The highest release a build folder requires, if any asks one. */
  public OptionalInt highest() {
    return required.values().stream().mapToInt(Integer::intValue).max();
  }

  /** Whether the folder has a Java build. */
  public boolean java() {
    return !required.isEmpty();
  }

  /**
   * The JDK in use: the one {@code javaHome} names (the project's {@code java.home}), when it is
   * among the found; else the fallback's; empty when none is known.
   */
  public Optional<Installed> inUse(String javaHome) {
    var written = javaHome.strip();
    Optional<Path> wanted =
        written.isEmpty()
            ? fallback
            : written.equals(chosen.written()) && chosen.home().isPresent()
                ? chosen.home()
                : Optional.of(Path.of(written));
    return wanted.flatMap(w -> jdks.stream().filter(j -> j.home().equals(w)).findFirst());
  }
}
