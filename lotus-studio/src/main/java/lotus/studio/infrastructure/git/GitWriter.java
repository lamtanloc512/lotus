package lotus.studio.infrastructure.git;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.git.GitPort;
import lotus.studio.application.Performer;
import lotus.studio.application.git.WriteGit;

/**
 * Performs every {@link WriteGit}: staging, unstaging, a hunk applied to the index, a discard, a
 * switch of branches, a fetch, a pull and a push. Git runs them one at a time per repository; a
 * failure carries git's own message.
 *
 * <p>Engine (OOP shell): runs git on the command's thread.
 */
@Singleton
public final class GitWriter implements Performer<WriteGit> {

  private final Gits gits;

  @Inject
  public GitWriter(Gits gits) {
    this.gits = gits;
  }

  @Override
  public Class<WriteGit> performs() {
    return WriteGit.class;
  }

  @Override
  public Boolean perform(WriteGit request) throws IOException {
    var git = gits.port();
    switch (request) {
      case WriteGit.Stage(var top, var paths) -> git.stage(top, paths);
      case WriteGit.Unstage(var top, var paths) -> git.unstage(top, paths);
      case WriteGit.Apply(var top, var path, var patch, var back) ->
          git.apply(top, path, patch, back ? GitPort.Apply.UNSTAGE : GitPort.Apply.STAGE);
      case WriteGit.DiscardHunk(var top, var path, var patch) ->
          git.apply(top, path, patch, GitPort.Apply.DISCARD);
      case WriteGit.Discard(var top, var tracked, var untracked) ->
          git.discard(top, tracked, untracked);
      case WriteGit.SwitchTo(var top, var branch, var create) -> git.switchTo(top, branch, create);
      case WriteGit.Fetch(var top) -> git.fetch(top);
      case WriteGit.Pull(var top) -> git.pull(top);
      case WriteGit.Push(var top, var remote, var branch) -> git.push(top, remote, branch);
    }
    return true;
  }
}
