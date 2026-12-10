package lotus.studio.application.workspace;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;

/** Forget the unsaved files kept for {@code root}, once they are open again. Value type. */
public record ForgetUnsaved(Optional<Path> root) implements Request<Boolean> {
  public ForgetUnsaved {
    Objects.requireNonNull(root, "root");
  }
}
