package lotus.studio.domain.runnables;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens to the run buttons in the editor's gutter. Value types. */
public sealed interface RunMessage extends Message {

  /** Run {@code runnable} of {@code file}: its button was pressed. */
  record Run(Path file, Runnables.Runnable runnable) implements RunMessage {
    public Run {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(runnable, "runnable");
    }
  }

  /**
   * How to run {@code runnable} of {@code file} ({@code language}), worked out from its project;
   * empty when it cannot be told.
   */
  record Planned(Path file, Runnables.Runnable runnable, Result<Optional<Runnables.Plan>> plan)
      implements RunMessage {
    public Planned {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(runnable, "runnable");
      Objects.requireNonNull(plan, "plan");
    }
  }
}
