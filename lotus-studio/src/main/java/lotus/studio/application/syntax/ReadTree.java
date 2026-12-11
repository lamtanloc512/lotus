package lotus.studio.application.syntax;

import java.util.Objects;
import java.util.Optional;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.syntax.Grammar;
import lotus.syntax.SyntaxTree;

/**
 * {@code text} read with {@code grammar}: again from {@code last} when it is a tree of that
 * grammar, else from scratch; empty when Tree-sitter's libraries or the grammar are not there.
 * Value type.
 */
public record ReadTree(Optional<SyntaxTree> last, Grammar grammar, Rope text)
    implements Request<Optional<SyntaxTree>> {
  public ReadTree {
    Objects.requireNonNull(last, "last");
    Objects.requireNonNull(grammar, "grammar");
    Objects.requireNonNull(text, "text");
  }
}
