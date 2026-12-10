package lotus.studio.infrastructure.pickers;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.git.Git;
import lotus.studio.application.Performer;
import lotus.studio.application.pickers.ReadPickers;
import lotus.studio.domain.pickers.Listing;
import lotus.studio.infrastructure.git.Gits;

/**
 * Performs every {@link ReadPickers}: a repository's worktrees, and its branches with them, the
 * checkout asked about named by its own path. Reads take no lock in the repository.
 *
 * <p>Its type names the family with {@code Object}: the container leaves out bean types with a
 * wildcard.
 *
 * <p>Engine (OOP shell): runs git on the command's thread.
 */
@Singleton
public final class PickerReader implements Performer<ReadPickers<Object>> {

  private final Gits gits;

  @Inject
  public PickerReader(Gits gits) {
    this.gits = gits;
  }

  @Override
  @SuppressWarnings("unchecked")
  public Class<ReadPickers<Object>> performs() {
    return (Class<ReadPickers<Object>>) (Class<?>) ReadPickers.class;
  }

  @Override
  public Object perform(ReadPickers<Object> request) throws IOException {
    var git = gits.port();
    ReadPickers<?> read = request;
    return switch (read) {
      case ReadPickers.Worktrees(var checkout) -> named(git.worktrees(checkout), checkout);
      case ReadPickers.Branches(var checkout) ->
          new Listing(git.branches(checkout), named(git.worktrees(checkout), checkout));
    };
  }

  /** {@code worktrees} with the one that is {@code checkout} on disk named by its path. */
  static List<Git.Worktree> named(List<Git.Worktree> worktrees, Path checkout) {
    var out = new ArrayList<Git.Worktree>();
    for (var w : worktrees) {
      boolean same;
      try {
        same = !w.bare() && !w.path().equals(checkout) && Files.isSameFile(w.path(), checkout);
      } catch (IOException | RuntimeException e) {
        same = false;
      }
      out.add(same ? new Git.Worktree(checkout, w.oid(), w.branch(), false, w.locked()) : w);
    }
    return out;
  }
}
