package lotus.studio.infrastructure.review;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.review.ReviewRequest;
import lotus.studio.infrastructure.git.Gits;

/**
 * Performs {@link ReviewRequest.CommitFiles}: the chosen files added to the index as they are on
 * disk, deletions included, then committed with the message written. Answers the new commit's
 * object id.
 *
 * <p>The commit records the index, so anything already staged in the folder goes with these files;
 * the panel says so before it commits.
 *
 * <p>Engine (OOP shell): runs git on the command's thread, one write at a time per repository.
 */
@Singleton
public final class ReviewCommitter implements Performer<ReviewRequest.CommitFiles> {

  private final Gits gits;

  @Inject
  public ReviewCommitter(Gits gits) {
    this.gits = gits;
  }

  @Override
  public Class<ReviewRequest.CommitFiles> performs() {
    return ReviewRequest.CommitFiles.class;
  }

  @Override
  public String perform(ReviewRequest.CommitFiles request) throws IOException {
    var git = gits.port();
    var folder = request.folder();
    var top =
        git.root(folder)
            .orElseThrow(() ->
                new IOException(
                    folder + " is not in a git repository, so there is nothing to commit to."));
    var paths = new ArrayList<String>(request.paths().size());
    for (var path : request.paths()) {
      paths.add(Relative.at(top, folder, path));
    }
    git.stage(top, List.copyOf(paths));
    return git.commit(top, request.message(), false);
  }
}
