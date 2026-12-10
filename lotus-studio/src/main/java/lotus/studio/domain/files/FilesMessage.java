package lotus.studio.domain.files;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Result;
import lotus.studio.domain.Message;
import lotus.studio.domain.settings.Settings;

/** What happens in the folder panel. Value types. */
public sealed interface FilesMessage extends Message {

  /** Ask the system's folder dialog for a folder to open (⌘O). */
  record Choose() implements FilesMessage {}

  /** The folder dialog answered: a folder, or empty when cancelled. */
  record Chosen(Result<Optional<Path>> folder) implements FilesMessage {}

  /** Open {@code root} in the panel. */
  record Open(Path root) implements FilesMessage {
    public Open {
      Objects.requireNonNull(root, "root");
    }
  }

  /** {@code folder}, listed. */
  record Listed(Path folder, Result<List<Entry>> entries) implements FilesMessage {}

  /** Fold or unfold {@code folder}. */
  record Toggle(Path folder) implements FilesMessage {}

  /** Pick {@code file}'s row. */
  record Select(Path file) implements FilesMessage {}

  /** Something changed on disk in each of {@code folders}; sent by the watcher, not the user. */
  record Changed(Set<Path> folders) implements FilesMessage {
    public Changed {
      folders = Set.copyOf(folders);
    }
  }

  /**
   * Follow exactly {@code folders} on disk from now on: the panel's and those of the open files;
   * sent when that set changes.
   */
  record Follow(Set<Path> folders) implements FilesMessage {
    public Follow {
      folders = Set.copyOf(folders);
    }
  }

  /** The watcher follows the folders it answered with. */
  record Watched(Result<Set<Path>> folders) implements FilesMessage {}

  /** The settings, written with the folder open. */
  record Saved(Result<Settings> settings) implements FilesMessage {}

  /**
   * The file of an archive read as a folder, {@code entry}, picked, was kept on the disk as {@code
   * copy}: the source the Java server gave for its type, else the entry as it is (ADR 0100).
   */
  record EntryKept(Path entry, Result<Path> copy) implements FilesMessage {
    public EntryKept {
      Objects.requireNonNull(entry, "entry");
      Objects.requireNonNull(copy, "copy");
    }
  }
}
