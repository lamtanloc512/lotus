package lotus.studio.domain.merges;

import java.nio.file.Path;
import java.util.Objects;
import lotus.git.Conflicts;
import lotus.studio.domain.Message;

/**
 * What happens to the merge conflicts shown in the editor (ADR 0117), each region known by its
 * file and the line it starts on, from 0. Value types.
 */
public sealed interface MergesMessage extends Message {

  /** Resolve the region of {@code file} that starts on line {@code line} by {@code how}. */
  record Accept(Path file, int line, Conflicts.Choice how) implements MergesMessage {
    public Accept {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(how, "how");
    }
  }

  /** {@link Accept} for the region at the caret of the file shown. */
  record AcceptAtCaret(Conflicts.Choice how) implements MergesMessage {
    public AcceptAtCaret {
      Objects.requireNonNull(how, "how");
    }
  }

  /** Compare the two sides of the region of {@code file} that starts on line {@code line}. */
  record Compare(Path file, int line) implements MergesMessage {
    public Compare {
      Objects.requireNonNull(file, "file");
    }
  }

  /** Close the comparison of a conflict's two sides. */
  record CloseCompare() implements MergesMessage {}

  /** Go to the next region of the file shown after the caret, or the one before it. */
  record Go(boolean next) implements MergesMessage {}
}
