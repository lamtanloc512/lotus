package lotus.syntax;

import io.github.treesitter.jtreesitter.NativeLibraryLookup;
import java.lang.foreign.Arena;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Tells jtreesitter where Tree-sitter's core library is: in the folder {@link TreeSitter#at} was
 * given, by absolute path, so no search path is set and no library of the system is taken by
 * mistake. Registered in {@code META-INF/services}; jtreesitter loads it with {@code ServiceLoader}
 * once, the first time it binds the library.
 */
@SuppressWarnings(
    "restricted") // loading the library is the point; hosts run with --enable-native-access
public final class Natives implements NativeLibraryLookup {

  private static volatile Path folder;

  /** For {@code ServiceLoader}. */
  public Natives() {}

  /** Sets the folder the core library is taken from; before jtreesitter's first use only. */
  static void from(Path dir) {
    folder = dir;
  }

  /** The core library's file in {@code dir}. */
  static Path core(Path dir) {
    return dir.resolve(System.mapLibraryName("tree-sitter"));
  }

  @Override
  public SymbolLookup get(Arena arena) {
    var dir = folder;
    if (dir == null || !Files.isRegularFile(core(dir))) {
      return name -> Optional.empty();
    }
    return SymbolLookup.libraryLookup(core(dir), arena);
  }
}
