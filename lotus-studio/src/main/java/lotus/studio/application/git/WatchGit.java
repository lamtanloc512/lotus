package lotus.studio.application.git;

import java.nio.file.Path;
import java.util.Set;
import lotus.studio.application.Request;

/**
 * Follow exactly {@code folders}, a repository's git folders, from now on; a change in one comes
 * back as {@code ChangesMessage.Touched}. Answers the folders followed. Value type.
 */
public record WatchGit(Set<Path> folders) implements Request<Set<Path>> {
  public WatchGit {
    folders = Set.copyOf(folders);
  }
}
