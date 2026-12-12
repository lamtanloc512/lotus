package lotus.studio.infrastructure.git;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDateTime;
import lotus.studio.application.Performer;
import lotus.studio.application.agent.MakeWorktree;
import lotus.studio.domain.agent.WorktreeSession;

/**
 * Performs {@link MakeWorktree}: {@code git worktree add -b} beside the checkout, named by the time
 * now, and the worktree's folder and branch.
 *
 * <p>Engine (OOP shell): runs git on the command's thread.
 */
@Singleton
public final class WorktreeMaker implements Performer<MakeWorktree> {

  private final Gits gits;

  @Inject
  public WorktreeMaker(Gits gits) {
    this.gits = gits;
  }

  @Override
  public Class<MakeWorktree> performs() {
    return MakeWorktree.class;
  }

  @Override
  public WorktreeSession perform(MakeWorktree request) throws IOException {
    var place = WorktreeSession.beside(request.repo(), LocalDateTime.now());
    if (Files.exists(place.folder())) {
      throw new IOException(place.folder() + " is there already; try again in a second");
    }
    gits.port().addWorktree(request.repo(), place.folder(), place.branch(), "HEAD");
    return place;
  }
}
