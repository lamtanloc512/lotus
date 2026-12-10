package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.studio.domain.files.Builds.Root;

/**
 * What a look one level into a listed folder found (ADR 0091). Value type.
 *
 * @param build whether the folder holds a build file
 * @param name the build's name, read from the folder's pom or Gradle settings
 * @param declared the roots the folder's pom declares, as paths
 * @param modules the folder's subfolders that hold a build file
 * @param chains the listings of the folders on chains of single folders below the folder
 */
public record Peek(
    boolean build,
    Optional<String> name,
    Map<Path, Root> declared,
    Set<Path> modules,
    Map<Path, List<Entry>> chains) {

  /** Nothing found. */
  public static final Peek NONE = new Peek(false, Optional.empty(), Map.of(), Set.of(), Map.of());

  public Peek {
    declared = Map.copyOf(declared);
    modules = Set.copyOf(modules);
    chains = Map.copyOf(chains);
  }
}
