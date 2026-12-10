package lotus.studio.infrastructure.git;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.git.Git;
import lotus.git.Patch;
import lotus.studio.application.Performer;
import lotus.studio.application.git.ReadGit;
import lotus.studio.domain.git.LineDiff;

/**
 * Performs every {@link ReadGit}: the branches, the history of HEAD, a commit's files and a file's
 * diff on one side of the index. Reads take no lock in the repository.
 *
 * <p>Its type names the family with {@code Object}: the container leaves out bean types with a
 * wildcard.
 *
 * <p>Engine (OOP shell): runs git on the command's thread.
 */
@Singleton
public final class GitReader implements Performer<ReadGit<Object>> {

  private final Gits gits;

  @Inject
  public GitReader(Gits gits) {
    this.gits = gits;
  }

  @Override
  @SuppressWarnings("unchecked")
  public Class<ReadGit<Object>> performs() {
    return (Class<ReadGit<Object>>) (Class<?>) ReadGit.class;
  }

  @Override
  public Object perform(ReadGit<Object> request) throws IOException {
    var git = gits.port();
    ReadGit<?> read = request;
    return switch (read) {
      case ReadGit.Branches(var top) -> git.branches(top);
      case ReadGit.Log(var top) -> git.log(top);
      case ReadGit.Touched(var top, var oid) -> git.touched(top, oid);
      case ReadGit.History(var top, var path) -> git.history(top, path);
      case ReadGit.Change(var top, var oid, var path) ->
          Patch.of(
              LineDiff.lines(
                  git.show(top, new Git.Ref(oid + "^"), path).orElse(""),
                  git.show(top, new Git.Ref(oid), path).orElse("")),
              3);
      case ReadGit.Diff(var top, var path, var staged) ->
          git.diff(top, staged ? Git.Compare.STAGED : Git.Compare.UNSTAGED, path, 3);
    };
  }
}
