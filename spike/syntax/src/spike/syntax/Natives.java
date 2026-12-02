package spike.syntax;

import io.github.treesitter.jtreesitter.NativeLibraryLookup;
import java.lang.foreign.Arena;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;

/**
 * SPIKE (task 5.1). Tells jtreesitter where libtree-sitter is, by absolute path, before it tries the system's
 * library search. Registered in {@code META-INF/services}; jtreesitter loads it with {@code ServiceLoader}.
 */
public final class Natives implements NativeLibraryLookup {

    @Override
    public SymbolLookup get(Arena arena) {
        var work = Path.of(System.getProperty("spike.work", "spike/syntax/work"));
        return SymbolLookup.libraryLookup(work.resolve("native").resolve(System.mapLibraryName("tree-sitter")), arena);
    }
}
