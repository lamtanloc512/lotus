package lotus.studio.infrastructure.syntax;

import jakarta.inject.Singleton;
import java.util.Optional;
import lotus.studio.application.Performer;
import lotus.studio.application.syntax.ReadTree;
import lotus.syntax.SyntaxTree;
import lotus.syntax.TreeSitter;

/**
 * Performs {@link ReadTree}: the text read again from the last tree of its grammar, through a
 * callback over the rope, or from scratch with the libraries {@link TreeSitter#configured} names;
 * empty when they or the grammar are not there.
 *
 * <p>Engine (OOP shell): runs on the command's thread; every read makes its own parser.
 */
@Singleton
public final class TreeReader implements Performer<ReadTree> {

  @Override
  public Class<ReadTree> performs() {
    return ReadTree.class;
  }

  @Override
  public Optional<SyntaxTree> perform(ReadTree request) {
    var last = request.last().filter(t -> t.grammar().equals(request.grammar()));
    if (last.isPresent()) {
      return Optional.of(last.get().next(request.text()));
    }
    return TreeSitter.configured()
        .flatMap(TreeSitter::at)
        .flatMap(t -> t.reader(request.grammar()))
        .map(r -> r.read(request.text()));
  }
}
