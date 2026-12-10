package lotus.studio.application.pickers;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.git.Git;
import lotus.studio.application.Request;
import lotus.studio.domain.pickers.Listing;

/**
 * Reads of a repository the title bar's pickers ask for. Git names checkouts by their real paths;
 * the checkout that is the folder asked about is named by that folder's own path, so a folder
 * opened through a link finds itself among them. Value types.
 *
 * @param <T> what it answers
 */
public sealed interface ReadPickers<T> extends Request<T> {

  /** The checkout asked about. */
  Path checkout();

  /** The worktrees of the repository {@code checkout} is in. */
  record Worktrees(Path checkout) implements ReadPickers<List<Git.Worktree>> {
    public Worktrees {
      Objects.requireNonNull(checkout, "checkout");
    }
  }

  /** The branches and the worktrees of the repository {@code checkout} is in. */
  record Branches(Path checkout) implements ReadPickers<Listing> {
    public Branches {
      Objects.requireNonNull(checkout, "checkout");
    }
  }
}
