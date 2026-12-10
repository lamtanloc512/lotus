package lotus.studio.domain.git;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Git's view of what is open: the last status of the open folder's repository, the machine that
 * reads it, each open file's base and blame, the Git page and the diff dialog. Value type.
 *
 * @param repo the last status read of the open folder, once there is one (a plain folder never has
 *     one)
 * @param run the status machine ({@link Run})
 * @param files what is known of each open text file's base in HEAD, by path
 * @param blame the commit of each line of the open files, by path
 * @param page the sidebar's Git page
 * @param diff the diff dialog, while open
 */
public record GitState(
    Optional<Repo> repo,
    Run run,
    Map<Path, Base> files,
    Map<Path, Blamed> blame,
    GitPage page,
    Optional<DiffView> diff) {

  /**
   * Whether a status is being read, and whether another is wanted. A burst of changes on disk costs
   * one wait and at most one more read, never one read each.
   */
  public enum Run {
    /** Nothing asked. */
    IDLE,
    /** A read is due once things stay quiet for {@link GitRules#QUIET}. */
    WAITING,
    /** A read runs. */
    RUNNING,
    /** A read runs and something changed since it began: one more follows. */
    AGAIN
  }

  /** Nothing known, nothing asked. */
  public static final GitState NONE =
      new GitState(Optional.empty(), Run.IDLE, Map.of(), Map.of(), GitPage.NONE, Optional.empty());

  public GitState {
    Objects.requireNonNull(repo, "repo");
    Objects.requireNonNull(run, "run");
    files = Map.copyOf(files);
    blame = Map.copyOf(blame);
    Objects.requireNonNull(page, "page");
    Objects.requireNonNull(diff, "diff");
  }

  public GitState repo(Optional<Repo> r) {
    return new GitState(r, run, files, blame, page, diff);
  }

  public GitState run(Run r) {
    return new GitState(repo, r, files, blame, page, diff);
  }

  public GitState files(Map<Path, Base> f) {
    return new GitState(repo, run, f, blame, page, diff);
  }

  public GitState blame(Map<Path, Blamed> b) {
    return new GitState(repo, run, files, b, page, diff);
  }

  public GitState page(GitPage p) {
    return new GitState(repo, run, files, blame, p, diff);
  }

  public GitState diff(Optional<DiffView> d) {
    return new GitState(repo, run, files, blame, page, d);
  }

  /** The git folders to follow beside the folders the panel shows. */
  public List<Path> watch() {
    return repo.map(Repo::watch).orElse(List.of());
  }

  /** The repository's top folder, once the status is known. */
  public Optional<Path> top() {
    return repo.map(Repo::top);
  }
}
