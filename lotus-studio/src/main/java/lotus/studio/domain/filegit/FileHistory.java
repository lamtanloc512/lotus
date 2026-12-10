package lotus.studio.domain.filegit;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.git.Git;

/**
 * The commits that changed a file, shown as a list over the editor (View File History). Value type.
 *
 * @param top the repository's top folder
 * @param file the file
 * @param path the file as git names it, relative to {@code top}
 * @param commits its commits, newest first
 */
public record FileHistory(Path top, Path file, String path, List<Git.Commit> commits) {

  public FileHistory {
    Objects.requireNonNull(top, "top");
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(path, "path");
    commits = List.copyOf(commits);
  }
}
