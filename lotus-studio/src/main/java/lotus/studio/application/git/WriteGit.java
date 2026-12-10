package lotus.studio.application.git;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.git.Patch;
import lotus.studio.application.Request;

/**
 * Changes to a repository the Git page asks for; git runs them one at a time per repository.
 * Answers {@code true} once done, or fails with git's own message. Value types.
 */
public sealed interface WriteGit extends Request<Boolean> {

  /** The repository's top folder. */
  Path top();

  /** Stage {@code paths} as they are on disk, deletions included. */
  record Stage(Path top, List<String> paths) implements WriteGit {
    public Stage {
      Objects.requireNonNull(top, "top");
      paths = List.copyOf(paths);
    }
  }

  /** Take {@code paths} out of the index, back to HEAD. */
  record Unstage(Path top, List<String> paths) implements WriteGit {
    public Unstage {
      Objects.requireNonNull(top, "top");
      paths = List.copyOf(paths);
    }
  }

  /** Take {@code patch}, one hunk of {@code path} not staged, out of the file on disk. */
  record DiscardHunk(Path top, String path, Patch patch) implements WriteGit {
    public DiscardHunk {
      Objects.requireNonNull(top, "top");
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(patch, "patch");
    }
  }

  /**
   * Add {@code patch}, one hunk of {@code path}, to the index, or take it out with {@code back}.
   */
  record Apply(Path top, String path, Patch patch, boolean back) implements WriteGit {
    public Apply {
      Objects.requireNonNull(top, "top");
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(patch, "patch");
    }
  }

  /**
   * Drop the changes not staged of {@code tracked}, back to the index, and delete {@code
   * untracked}: what {@code GitRules.discarding} planned.
   */
  record Discard(Path top, List<String> tracked, List<String> untracked) implements WriteGit {
    public Discard {
      Objects.requireNonNull(top, "top");
      tracked = List.copyOf(tracked);
      untracked = List.copyOf(untracked);
    }
  }

  /** Check out {@code branch}, first making it at HEAD with {@code create}. */
  record SwitchTo(Path top, String branch, boolean create) implements WriteGit {
    public SwitchTo {
      Objects.requireNonNull(top, "top");
      Objects.requireNonNull(branch, "branch");
    }
  }

  /** Ask every remote what it has. */
  record Fetch(Path top) implements WriteGit {
    public Fetch {
      Objects.requireNonNull(top, "top");
    }
  }

  /** Bring the upstream's commits in when no merge is needed. */
  record Pull(Path top) implements WriteGit {
    public Pull {
      Objects.requireNonNull(top, "top");
    }
  }

  /** Send {@code branch} to {@code remote} and track it there. */
  record Push(Path top, String remote, String branch) implements WriteGit {
    public Push {
      Objects.requireNonNull(top, "top");
      Objects.requireNonNull(remote, "remote");
      Objects.requireNonNull(branch, "branch");
    }
  }
}
