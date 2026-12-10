package lotus.studio.application.workspace;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.workspace.Found;

/**
 * Read what was kept for {@code root}: its window when {@code snapshot} (with what each of its
 * files holds now) and its unsaved files (with what each file holds on disk now). A kept file that
 * cannot be read is as if not kept. Value type.
 */
public record LoadWorkspace(Optional<Path> root, boolean snapshot) implements Request<Found> {
  public LoadWorkspace {
    Objects.requireNonNull(root, "root");
  }
}
