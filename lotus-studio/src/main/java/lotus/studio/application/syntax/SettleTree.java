package lotus.studio.application.syntax;

import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.syntax.Trees;
import lotus.syntax.SyntaxTree;

/** {@code tree} read whole again if it has an error, and where its text folds. Value type. */
public record SettleTree(SyntaxTree tree) implements Request<Trees.Settled> {
  public SettleTree {
    Objects.requireNonNull(tree, "tree");
  }
}
