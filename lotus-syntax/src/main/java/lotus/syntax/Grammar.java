package lotus.syntax;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;

/**
 * A language Tree-sitter can read: the native library its parser is in, the symbol that gives it,
 * the TextMate scope its tokens are named under, and its queries, shipped as resources of this
 * module. Value type.
 *
 * @param name the language's name, as Lotuspad's language table names it
 * @param library the library's base name: {@code tree-sitter-java} is {@code
 *     libtree-sitter-java.dylib} on macOS, {@code libtree-sitter-java.so} on Linux and {@code
 *     tree-sitter-java.dll} on Windows
 * @param symbol the function in the library that returns the language
 * @param scope the root TextMate scope, such as {@code source.java}
 * @param folds the node types that fold: a node of one of them that spans lines is a fold range
 */
public record Grammar(String name, String library, String symbol, String scope, Set<String> folds) {

  public Grammar {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(library, "library");
    Objects.requireNonNull(symbol, "symbol");
    Objects.requireNonNull(scope, "scope");
    folds = Set.copyOf(folds);
  }

  /** Java, from tree-sitter-java 0.23.5. */
  public static final Grammar JAVA =
      new Grammar(
          "Java",
          "tree-sitter-java",
          "tree_sitter_java",
          "source.java",
          Set.of(
              "class_body",
              "interface_body",
              "enum_body",
              "annotation_type_body",
              "constructor_body",
              "block",
              "switch_block",
              "array_initializer",
              "block_comment"));

  /**
   * The highlight query: captures named with TextMate scopes, refined by the node's text with
   * {@code #match?}, {@code #eq?} and {@code #any-of?}; see {@link TextChecks}.
   */
  String highlights() {
    var file = "/lotus/syntax/" + library.substring("tree-sitter-".length()) + "/highlights.scm";
    try (var in = Grammar.class.getResourceAsStream(file)) {
      if (in == null) {
        throw new IllegalStateException("no " + file);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
