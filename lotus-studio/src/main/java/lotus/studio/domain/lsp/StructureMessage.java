package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.SelectionRanges;
import lotus.studio.domain.Message;

/**
 * What happens with the shown text's structure (ADR 0120): its folding ranges asked once the text
 * rests and answered, and the editor's Expand Selection asked and answered. Value types.
 */
public sealed interface StructureMessage extends Message {

  /** {@code file}'s text rested on {@code text}: ask for its folding ranges, if nothing changed. */
  record FoldsDue(Path file, Rope text) implements StructureMessage {}

  /** The server's folding ranges of {@code file} while it held {@code text}. */
  record Folded(Path file, Rope text, Result<List<Lsp.Folding>> folds)
      implements StructureMessage {}

  /** {@code file}'s editor asks for the ranges Expand Selection grows through. */
  record Expand(Path file, SelectionRanges.Ask ask) implements StructureMessage {}

  /** The answer to {@code file}'s Expand Selection. */
  record Expanded(Path file, SelectionRanges ranges) implements StructureMessage {}
}
