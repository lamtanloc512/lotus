package lotus.studio.domain.git;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.git.Git;

/**
 * What one {@code git status} found, with how to reach it from the folder panel's paths. Value
 * type.
 *
 * <p>Laws ({@code RepoLawsTest}): a folder's tint is at least as urgent as every file's under it; a
 * file git does not name, outside any untracked or ignored folder, is clean; ignored files never
 * tint the folders above them.
 *
 * @param top the repository's top folder in the spelling of the folder that is open (git prints
 *     real paths)
 * @param status git's answer, ignored files included
 * @param tints the tint of each changed path and of each folder with something changed inside, by
 *     the path relative to {@code top} with {@code /}; ignored files are left out
 * @param direct the tint of each path git itself named (a file, or an untracked or ignored folder
 *     as one entry)
 * @param watch the repository's git folders to follow: where HEAD, the index and the branch's ref
 *     are written
 * @param origin the remote a push or a publish goes to ({@code origin}, else the first), if any
 */
public record Repo(
    Path top,
    Git.Status status,
    Map<String, Git.Tint> tints,
    Map<String, Git.Tint> direct,
    List<Path> watch,
    Optional<Git.Remote> origin) {

  public Repo {
    Objects.requireNonNull(top, "top");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(origin, "origin");
    tints = Map.copyOf(tints);
    direct = Map.copyOf(direct);
    watch = List.copyOf(watch);
  }

  /** The repository at {@code top} as {@code status} describes it. */
  public static Repo of(
      Path top, Git.Status status, List<Path> watch, Optional<Git.Remote> origin) {
    var direct = new HashMap<String, Git.Tint>();
    for (var e : status.entries()) {
      direct.merge(GitRules.pathOf(e), Git.Tint.of(e), Git.Tint::combine);
    }
    var changed = status.entries().stream().filter(e -> !(e instanceof Git.Ignored)).toList();
    return new Repo(
        top, status, Git.tints(new Git.Status(status.head(), changed)), direct, watch, origin);
  }

  /** {@code file} as git names it, relative to the top folder; empty outside the repository. */
  public Optional<String> relative(Path file) {
    var path = file.toAbsolutePath().normalize();
    if (!path.startsWith(top)) {
      return Optional.empty();
    }
    return Optional.of(top.relativize(path).toString().replace('\\', '/'));
  }

  /**
   * A file's own tint: the one git gave it, else that of the untracked or ignored folder it is in,
   * else {@link Git.Tint#CLEAN}.
   */
  public Git.Tint tintOfFile(String relative) {
    for (var p = relative; ; p = p.substring(0, p.lastIndexOf('/'))) {
      var tint = direct.get(p);
      if (tint != null) {
        return tint;
      }
      if (p.indexOf('/') < 0) {
        return Git.Tint.CLEAN;
      }
    }
  }

  /**
   * A folder's tint: the most urgent below it, or that of the untracked or ignored folder it is in.
   */
  public Git.Tint tintOfFolder(String relative) {
    return Git.Tint.combine(tints.getOrDefault(relative, Git.Tint.CLEAN), tintOfFile(relative));
  }

  /** The tint of the file or folder at {@code path}, when git has something to say of it. */
  public Optional<Git.Tint> tint(Path path, boolean folder) {
    return relative(path)
        .map(rel -> folder ? tintOfFolder(rel) : tintOfFile(rel))
        .filter(t -> t != Git.Tint.CLEAN);
  }

  /** The commit HEAD is at, or {@code ""} before the first commit. */
  public String head() {
    return status.head().oid();
  }

  /** How many files the Git page lists: ignored ones left out. */
  public int changes() {
    int n = 0;
    for (var e : status.entries()) {
      if (!(e instanceof Git.Ignored)) {
        n++;
      }
    }
    return n;
  }
}
