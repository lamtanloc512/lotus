package lotus.syntax;

import io.github.treesitter.jtreesitter.Language;
import io.github.treesitter.jtreesitter.Parser;
import java.lang.foreign.Arena;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tree-sitter's core library and the grammars loaded beside it, for the life of the process. Engine
 * (OOP): the libraries stay loaded once loaded, as a font does, and nothing here is closed.
 *
 * <p>Everything is optional: with no core library in the folder, or a grammar's library missing or
 * refused, the answer is empty and the caller keeps its lexer (ADR 0122). Thread-safe.
 */
@SuppressWarnings(
    "restricted") // loading the libraries is the point; hosts run with --enable-native-access
public final class TreeSitter {

  private static final Map<Path, Optional<TreeSitter>> LOADED = new ConcurrentHashMap<>();

  private final Path folder;
  private final Map<Grammar, Optional<Reader>> readers = new ConcurrentHashMap<>();

  private TreeSitter(Path folder) {
    this.folder = folder;
  }

  /**
   * The folder named by the system property {@code lotus.syntax.natives}, else by the environment
   * variable {@code LOTUS_TREE_SITTER}, if either is set.
   */
  public static Optional<Path> configured() {
    var p = System.getProperty("lotus.syntax.natives");
    if (p == null || p.isBlank()) {
      p = System.getenv("LOTUS_TREE_SITTER");
    }
    return p == null || p.isBlank() ? Optional.empty() : Optional.of(Path.of(p));
  }

  /**
   * Tree-sitter from the libraries in {@code folder}: its core library, {@code libtree-sitter} as
   * the platform names it, and each grammar's beside it. Empty when the core library is not there
   * or does not load. The first folder that loads is the process's: jtreesitter binds the core
   * library once.
   */
  public static Optional<TreeSitter> at(Path folder) {
    var dir = folder.toAbsolutePath().normalize();
    return LOADED.computeIfAbsent(dir, TreeSitter::load);
  }

  private static Optional<TreeSitter> load(Path dir) {
    if (!Files.isRegularFile(Natives.core(dir))) {
      return Optional.empty();
    }
    Natives.from(dir);
    try {
      new Parser().close();
      return Optional.of(new TreeSitter(dir));
    } catch (RuntimeException | LinkageError e) {
      return Optional.empty();
    }
  }

  /** The reader of {@code grammar}, or empty when its library is not in the folder or fails. */
  public Optional<Reader> reader(Grammar grammar) {
    return readers.computeIfAbsent(grammar, this::open);
  }

  private Optional<Reader> open(Grammar g) {
    var file = folder.resolve(System.mapLibraryName(g.library()));
    if (!Files.isRegularFile(file)) {
      return Optional.empty();
    }
    try {
      var language = Language.load(SymbolLookup.libraryLookup(file, Arena.global()), g.symbol());
      return Optional.of(Reader.of(g, language));
    } catch (RuntimeException | LinkageError e) {
      return Optional.empty();
    }
  }
}
