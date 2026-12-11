package lotus.studio.infrastructure.syntax;

import jakarta.inject.Singleton;
import lotus.studio.application.Performer;
import lotus.studio.application.syntax.SettleTree;
import lotus.studio.domain.syntax.Trees;

/**
 * Performs {@link SettleTree}: the tree read whole again when it has an error, and its folds.
 *
 * <p>Engine (OOP shell): runs on the command's thread.
 */
@Singleton
public final class TreeSettler implements Performer<SettleTree> {

  @Override
  public Class<SettleTree> performs() {
    return SettleTree.class;
  }

  @Override
  public Trees.Settled perform(SettleTree request) {
    var settled = request.tree().settled();
    return new Trees.Settled(settled, settled.folds());
  }
}
