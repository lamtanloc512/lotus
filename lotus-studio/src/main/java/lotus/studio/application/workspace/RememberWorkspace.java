package lotus.studio.application.workspace;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.workspace.Snapshot;
import lotus.studio.domain.workspace.Unsaved;

/**
 * Hold {@code root}'s window and unsaved files in memory, the newest replacing the last, and write
 * them as {@link KeepWorkspace} does if the app ends without quitting; a quit that keeps them
 * forgets what is held. Writes nothing now. Value type.
 */
public record RememberWorkspace(
    Optional<Path> root, Optional<Snapshot> snapshot, List<Unsaved.Kept> unsaved)
    implements Request<Boolean> {
  public RememberWorkspace {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(snapshot, "snapshot");
    unsaved = List.copyOf(unsaved);
  }
}
