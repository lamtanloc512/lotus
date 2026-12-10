package lotus.studio.application.workspace;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.workspace.Snapshot;
import lotus.studio.domain.workspace.Unsaved;

/**
 * Keep {@code root}'s window and unsaved files for the next launch on it, each written whole and
 * moved in, so a crash never leaves half of one: the snapshot when there is one (else the kept one
 * is forgotten), the unsaved files when there are any (else the kept ones are forgotten). Answers
 * {@code true} once both are on disk. Value type.
 *
 * @param root the folder, or empty for the window with no folder
 * @param snapshot the window as it is, or empty when it is not restored
 * @param unsaved the files with unsaved edits to keep
 */
public record KeepWorkspace(
    Optional<Path> root, Optional<Snapshot> snapshot, List<Unsaved.Kept> unsaved)
    implements Request<Boolean> {
  public KeepWorkspace {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(snapshot, "snapshot");
    unsaved = List.copyOf(unsaved);
  }
}
