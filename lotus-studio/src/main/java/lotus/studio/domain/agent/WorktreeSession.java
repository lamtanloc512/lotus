package lotus.studio.domain.agent;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Where a session started in a worktree of its own works (New Session in a Worktree): a folder
 * beside the repository's checkout, on a new branch, both named by the time it was made. Value
 * type.
 *
 * <p>Laws ({@code WorktreeSessionLawsTest}): the folder is a sibling of the checkout and starts
 * with its name; two different seconds give two different folders and branches; the branch is a
 * name git takes (no space, no {@code ..}, no {@code ~^:?*[\}, not ending in {@code .} or {@code
 * /}).
 *
 * @param folder the worktree's folder
 * @param branch the branch it is made on, started from the checkout's {@code HEAD}
 */
public record WorktreeSession(Path folder, String branch) {

  private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

  public WorktreeSession {
    Objects.requireNonNull(folder, "folder");
    Objects.requireNonNull(branch, "branch");
  }

  /** The worktree beside the checkout {@code repo} made at {@code at}. */
  public static WorktreeSession beside(Path repo, LocalDateTime at) {
    var stamp = at.format(STAMP);
    var name = repo.getFileName() == null ? "work" : repo.getFileName().toString();
    return new WorktreeSession(repo.resolveSibling(name + "-" + stamp), "lotus/" + stamp);
  }
}
