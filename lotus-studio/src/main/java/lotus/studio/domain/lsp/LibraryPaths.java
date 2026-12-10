package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;

/**
 * The paths of library files kept from a language server's answers: {@code
 * <home>/sources/<server>/<container>/<hash>/<name>}, where {@code <home>} is {@code .lotus-studio}
 * (or Lotuspad's {@code .lotuspad}). Pure functions of the path.
 *
 * <p>Laws: {@link #label} of a path that is not held is its file name; {@link #container} is
 * present exactly for held paths of that shape.
 */
public final class LibraryPaths {

  private LibraryPaths() {}

  private static final Set<String> HOME_FOLDERS = Set.of(".lotus-studio", ".lotuspad");

  private static final String SOURCES = "sources";

  /** Whether {@code file} is a kept library file: below {@code <home>/sources}. */
  public static boolean holds(Path file) {
    return sourcesIndex(file) >= 0;
  }

  /**
   * What a tab shows of where a library file came from: {@code String.java — java.base}; the file's
   * name alone when it is not a library file.
   */
  public static String label(Path file) {
    var name = file.getFileName().toString();
    return container(file).map(c -> name + " — " + c).orElse(name);
  }

  /**
   * The module, jar or folder a library file came from ({@code java.base}), when {@code file} is
   * one.
   */
  public static Optional<String> container(Path file) {
    int at = sourcesIndex(file);
    return at >= 0 && file.getNameCount() == at + 5
        ? Optional.of(file.getName(at + 2).toString())
        : Optional.empty();
  }

  private static int sourcesIndex(Path file) {
    for (int i = 0; i + 1 < file.getNameCount(); i++) {
      if (HOME_FOLDERS.contains(file.getName(i).toString())
          && file.getName(i + 1).toString().equals(SOURCES)) {
        return i + 1;
      }
    }
    return -1;
  }
}
