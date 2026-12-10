package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.lsp.Goal;
import lotus.studio.domain.lsp.Lsp;

/** Where to go from {@code at} of {@code file}, as {@code goal} asks. Value type. */
public record FindPlaces(Path file, Lsp.Pos at, Goal goal) implements Request<List<Lsp.Location>> {
  public FindPlaces {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(at, "at");
    Objects.requireNonNull(goal, "goal");
  }
}
