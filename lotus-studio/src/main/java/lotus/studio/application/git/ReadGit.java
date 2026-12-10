package lotus.studio.application.git;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.git.Git;
import lotus.git.Patch;
import lotus.studio.application.Request;

/**
 * Reads of a repository the Git page asks for, each answering what its type says. Value types.
 *
 * @param <T> what it answers
 */
public sealed interface ReadGit<T> extends Request<T> {

  /** The repository's top folder. */
  Path top();

  /** The local and remote branches. */
  record Branches(Path top) implements ReadGit<List<Git.Branch>> {
    public Branches {
      Objects.requireNonNull(top, "top");
    }
  }

  /** The last commits of HEAD, newest first. */
  record Log(Path top) implements ReadGit<List<Git.Commit>> {
    public Log {
      Objects.requireNonNull(top, "top");
    }
  }

  /** The files commit {@code oid} changed. */
  record Touched(Path top, String oid) implements ReadGit<List<Git.Touched>> {
    public Touched {
      Objects.requireNonNull(top, "top");
      Objects.requireNonNull(oid, "oid");
    }
  }

  /** {@code path}'s changes on one side of the index, with three lines of context. */
  record Diff(Path top, String path, boolean staged) implements ReadGit<Patch> {
    public Diff {
      Objects.requireNonNull(top, "top");
      Objects.requireNonNull(path, "path");
    }
  }
}
