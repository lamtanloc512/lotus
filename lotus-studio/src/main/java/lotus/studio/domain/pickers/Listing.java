package lotus.studio.domain.pickers;

import java.util.List;
import lotus.git.Git;

/**
 * What git said when the branch picker opened: the branches and the repository's worktrees. Value
 * type.
 */
public record Listing(List<Git.Branch> branches, List<Git.Worktree> worktrees) {
  public Listing {
    branches = List.copyOf(branches);
    worktrees = List.copyOf(worktrees);
  }
}
