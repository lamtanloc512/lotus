package lotus.studio.domain.workspace;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.domain.editor.Contents;

/**
 * What was found for a folder at launch: its window as it was left, what its files hold now, and
 * the unsaved files kept when Lotus Studio quit, each with what its file holds on disk now. Value
 * type.
 *
 * @param snapshot the window as it was left, when it was kept and restoring is on
 * @param files what each file of the snapshot's tabs holds now; a file gone is not here
 * @param unsaved the files kept unsaved at quit, each with its file on disk now, empty when gone
 */
public record Found(
    Optional<Snapshot> snapshot, Map<Path, Contents> files, List<Unsaved.KeptOnDisk> unsaved) {

  /** Nothing found. */
  public static final Found NOTHING = new Found(Optional.empty(), Map.of(), List.of());

  public Found {
    Objects.requireNonNull(snapshot, "snapshot");
    files = Map.copyOf(files);
    unsaved = List.copyOf(unsaved);
  }

  /** Whether there is nothing to restore. */
  public boolean empty() {
    return snapshot.isEmpty() && unsaved.isEmpty();
  }
}
