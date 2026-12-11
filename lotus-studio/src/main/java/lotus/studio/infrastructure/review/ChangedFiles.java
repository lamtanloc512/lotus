package lotus.studio.infrastructure.review;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lotus.studio.application.Performer;
import lotus.studio.application.review.ReviewRequest;
import lotus.studio.infrastructure.git.Gits;

/**
 * Performs {@link ReviewRequest.ListChanged}: one {@code git status} of the folder's repository,
 * and the session's files that git still lists as changed, in the session's own order.
 *
 * <p>Outside a repository, or without git, every file the session changed is answered as it came:
 * there is no index that could disagree.
 *
 * <p>Engine (OOP shell): runs git on the command's thread.
 */
@Singleton
public final class ChangedFiles implements Performer<ReviewRequest.ListChanged> {

  private final Gits gits;

  @Inject
  public ChangedFiles(Gits gits) {
    this.gits = gits;
  }

  @Override
  public Class<ReviewRequest.ListChanged> performs() {
    return ReviewRequest.ListChanged.class;
  }

  @Override
  public List<String> perform(ReviewRequest.ListChanged request) throws IOException {
    var git = gits.port();
    var folder = request.folder();
    var top = git.root(folder);
    if (top.isEmpty()) {
      return request.paths();
    }
    Set<String> changed = new HashSet<>();
    Set<String> folders = new HashSet<>();
    for (var entry : git.status(top.get()).entries()) {
      changed.add(entry.path());
      if (entry.path().endsWith("/")) {
        folders.add(entry.path());
      }
    }
    var out = new ArrayList<String>();
    for (var path : request.paths()) {
      var named = Relative.at(top.get(), folder, path);
      if (changed.contains(named) || underFolders(folders, named)) {
        out.add(path);
      }
    }
    return List.copyOf(out);
  }

  /** Whether {@code path} lies in a folder git lists whole, as it lists a new folder at once. */
  private static boolean underFolders(Set<String> folders, String path) {
    for (int i = path.indexOf('/'); i >= 0; i = path.indexOf('/', i + 1)) {
      if (folders.contains(path.substring(0, i + 1))) {
        return true;
      }
    }
    return false;
  }
}
