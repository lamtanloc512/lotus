package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Set;
import lotus.studio.application.Request;

/**
 * Follow exactly {@code folders} on disk from now on; a change in one comes back as {@code
 * FilesMessage.Changed}. Answers the folders followed. Value type.
 */
public record WatchFolders(Set<Path> folders) implements Request<Set<Path>> {
  public WatchFolders {
    folders = Set.copyOf(folders);
  }
}
