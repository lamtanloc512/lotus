package lotus.syntax;

import java.util.Optional;
import net.jqwik.api.lifecycle.LifecycleContext;
import net.jqwik.api.lifecycle.SkipExecutionHook;

/**
 * The Java reader from the libraries named by {@code -Dlotus.syntax.natives} or {@code
 * LOTUS_TREE_SITTER}, for the laws that parse; they are skipped where there is none.
 */
final class Natived implements SkipExecutionHook {

  private static final Optional<Reader> JAVA =
      TreeSitter.configured().flatMap(TreeSitter::at).flatMap(t -> t.reader(Grammar.JAVA));

  static Reader java() {
    return JAVA.orElseThrow();
  }

  @Override
  public SkipResult shouldBeSkipped(LifecycleContext context) {
    return JAVA.isPresent()
        ? SkipResult.doNotSkip()
        : SkipResult.skip("no Tree-sitter libraries: set LOTUS_TREE_SITTER");
  }
}
