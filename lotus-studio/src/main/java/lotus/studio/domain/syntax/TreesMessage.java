package lotus.studio.domain.syntax;

import java.nio.file.Path;
import java.util.Optional;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.domain.Message;
import lotus.syntax.SyntaxTree;

/** What happens with Tree-sitter's trees of the open documents (ADR 0122). Value types. */
public sealed interface TreesMessage extends Message {

  /** {@code file}'s text {@code text} read: the tree, or empty when it cannot be. */
  record Read(Path file, Rope text, Result<Optional<SyntaxTree>> tree) implements TreesMessage {}

  /** {@code file}'s text rested on {@code text}. */
  record Rested(Path file, Rope text) implements TreesMessage {}

  /** {@code file}'s tree settled, and its folds. */
  record Settled(Path file, Trees.Settled settled) implements TreesMessage {}
}
