package lotus.studio.domain.filegit;

import java.util.Optional;
import lotus.api.Result;
import lotus.git.Git;
import lotus.git.Permalink;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.editor.text.SelectedLines;
import lotus.studio.domain.git.BlameRules;
import lotus.studio.domain.search.FindRules;

/**
 * What git says of the file shown, read from the last status: whether it is in the repository,
 * whether a permalink can be made, the link itself, and the commit of the caret's line. Pure.
 */
public final class FileGitRules {

  private FileGitRules() {}

  /** A permalink, and whether the file has changes not committed (the link shows the committed). */
  public record Link(String url, boolean changed) {}

  /** The text file shown, when it is saved somewhere. */
  public static Optional<Tab.Doc> shown(Studio s) {
    return FindRules.doc(s).filter(d -> !d.untitled());
  }

  /** Whether the file shown is in the repository of the open folder: history can be asked. */
  public static boolean inRepository(Studio s) {
    var repo = s.git().repo();
    return repo.isPresent() && shown(s).flatMap(d -> repo.get().relative(d.file())).isPresent();
  }

  /** Whether it is, and the repository has a remote: a permalink can be made. */
  public static boolean hasRemote(Studio s) {
    return inRepository(s) && s.git().repo().orElseThrow().origin().isPresent();
  }

  /**
   * The link to the lines the caret or selection of the file shown touches, at the commit HEAD is
   * on; or what to tell the user when there is none.
   *
   * <p>Laws ({@code FileGitRulesTest}): a link is made only for a saved file in a repository with a
   * remote and a commit; its line numbers are the selection's, from 1.
   */
  public static Result<Link> permalink(Studio s) {
    var doc = shown(s);
    if (doc.isEmpty()) {
      return Result.err("Save the file first: a permalink is for a file in a repository");
    }
    var d = doc.get();
    var repo = s.git().repo();
    var path = repo.flatMap(r -> r.relative(d.file()));
    if (path.isEmpty()) {
      return Result.err("Not in a git repository: there is no link to make");
    }
    var r = repo.get();
    if (r.origin().isEmpty()) {
      return Result.err("No remote: the repository has no remote to link to");
    }
    var commit = r.status().head().oid();
    if (commit.isEmpty()) {
      return Result.err("No commit yet: a permalink needs a commit to point at");
    }
    var lines = SelectedLines.of(d.text(), d.caret().start(), d.caret().end());
    var remote = r.origin().get().url();
    var link = Permalink.of(remote, commit, path.get(), lines.first() + 1, lines.last() + 1);
    if (link.isEmpty()) {
      return Result.err(
          "No permalink for this host: Lotus Studio links to GitHub, GitLab and Bitbucket; "
              + remote
              + " is none of them");
    }
    boolean changed =
        r.status().entries().stream()
            .anyMatch(e ->
                !(e instanceof Git.Ignored)
                    && (e.path().equals(path.get())
                        || e instanceof Git.Renamed n && n.from().equals(path.get())));
    return Result.ok(new Link(link.get(), changed));
  }

  /** The commit that last changed the caret's line of the file shown, once its blame is known. */
  public static Optional<Git.Commit> lineCommit(Studio s) {
    return shown(s).flatMap(d -> BlameRules.lineCommit(s.git(), d));
  }

  /** Whether the caret's line has a commit to show. */
  public static boolean hasLineCommit(Studio s) {
    return lineCommit(s).filter(c -> !c.uncommitted()).isPresent();
  }
}
