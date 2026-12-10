package lotus.studio.domain.terminal;

import java.util.Objects;
import lotus.process.Exit;

/** How a terminal's program stands: running (or starting), or ended. Value types. */
public sealed interface TermStatus {

  /** Running, or starting. */
  record Running() implements TermStatus {}

  /** Ended with {@code exit}. */
  record Ended(Exit exit) implements TermStatus {
    public Ended {
      Objects.requireNonNull(exit, "exit");
    }
  }
}
