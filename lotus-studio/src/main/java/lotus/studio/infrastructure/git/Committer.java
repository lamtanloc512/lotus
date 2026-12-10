package lotus.studio.infrastructure.git;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.studio.application.Performer;
import lotus.studio.application.git.CommitStaged;

/**
 * Performs {@link CommitStaged}: the commit, the repository's hooks run, and its object id.
 *
 * <p>Engine (OOP shell): runs git on the command's thread.
 */
@Singleton
public final class Committer implements Performer<CommitStaged> {

  private final Gits gits;

  @Inject
  public Committer(Gits gits) {
    this.gits = gits;
  }

  @Override
  public Class<CommitStaged> performs() {
    return CommitStaged.class;
  }

  @Override
  public String perform(CommitStaged request) throws IOException {
    return gits.port().commit(request.top(), request.message(), request.amend());
  }
}
