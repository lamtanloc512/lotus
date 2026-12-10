package lotus.studio.domain.filegit;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.api.Result;
import lotus.git.Git;
import lotus.git.Patch;
import lotus.studio.domain.Message;

/** What git says about the file in the editor, asked for by the user. Value types. */
public sealed interface FileGitMessage extends Message {

  /**
   * Copy a link to the caret's line, or to the selected lines, on the repository's web host, at the
   * commit HEAD is on (Copy Permalink to Line).
   */
  record CopyPermalink() implements FileGitMessage {}

  /** List the commits that changed the file shown (View File History). */
  record ShowHistory() implements FileGitMessage {}

  /** The commits of {@code path} in the repository at {@code top}, or why there are none. */
  record Historied(Path top, Path file, String path, Result<List<Git.Commit>> commits)
      implements FileGitMessage {
    public Historied {
      Objects.requireNonNull(top, "top");
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(path, "path");
    }
  }

  /** Close the list of commits. */
  record CloseHistory() implements FileGitMessage {}

  /** Show the diff {@code commit} made to {@code path} of the repository at {@code top}. */
  record OpenCommit(Path top, String path, Git.Commit commit) implements FileGitMessage {
    public OpenCommit {
      Objects.requireNonNull(top, "top");
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(commit, "commit");
    }
  }

  /** What {@code commit} did to {@code path}, read. */
  record CommitRead(String path, Git.Commit commit, Result<Patch> change)
      implements FileGitMessage {
    public CommitRead {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(commit, "commit");
    }
  }

  /** Show the commit that last changed the caret's line (Show Commit for Line). */
  record ShowLineCommit() implements FileGitMessage {}
}
