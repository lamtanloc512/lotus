package lotus.studio.domain.agent;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.Session;
import lotus.git.Git;

/**
 * The git worktrees a session works in, each with its branch, for the overview's Worktrees section
 * (ADR 0124): the one its folder is in first, then every other checkout of the same repository it
 * named in a command or a tool's path, in the order it first did, then those it only changed files
 * in. Git's list of worktrees is read when the folder opens ({@code Pickers.checkouts}).
 *
 * <p>Pure functions (FP). Laws ({@code SessionTreesLawsTest}): the session's own checkout is always
 * there and first; every tree is one of the repository's, named once; a session that names no other
 * checkout works in its own alone; more items never take a tree away; the files counted add up to
 * the changes inside the repository's checkouts.
 */
public final class SessionTrees {

  private static final Pattern WORD = Pattern.compile("[^\\s'\"`;&|()<>=\\\\]+");

  private SessionTrees() {}

  /**
   * A checkout the session works in.
   *
   * @param worktree the checkout and its branch
   * @param home whether the session's folder is in it
   * @param files how many files the session changed in it
   */
  public record Tree(Git.Worktree worktree, boolean home, int files) {

    /** What the overview calls its branch: the branch, else the commit it is on, shortened. */
    public String label() {
      if (!worktree.branch().isEmpty()) {
        return worktree.branch();
      }
      var oid = worktree.oid();
      return oid.isEmpty() ? "detached" : oid.substring(0, Math.min(7, oid.length()));
    }

    /** Whether no branch is checked out in it. */
    public boolean detached() {
      return worktree.branch().isEmpty();
    }
  }

  /**
   * The checkouts session {@code s}, working in {@code root}, works in among {@code worktrees};
   * none when {@code root} is in none of them.
   */
  public static List<Tree> of(Session s, Path root, List<Git.Worktree> worktrees) {
    var real = worktrees.stream().filter(w -> !w.bare()).toList();
    var dir = root.toAbsolutePath().normalize();
    var home = owner(dir, real);
    if (home.isEmpty()) {
      return List.of();
    }
    var found = new LinkedHashMap<Git.Worktree, Integer>();
    found.put(home.get(), 0);
    for (var item : s.items()) {
      if (item instanceof Session.Tool tool) {
        named(dir, tool.path(), real).ifPresent(w -> found.putIfAbsent(w, 0));
        var words = WORD.matcher(tool.input());
        while (words.find()) {
          var word = words.group();
          if (word.contains("/") || word.startsWith("..")) {
            named(dir, word, real).ifPresent(w -> found.putIfAbsent(w, 0));
          }
        }
      }
    }
    for (var path : s.changes().keySet()) {
      named(dir, path, real).ifPresent(w -> found.merge(w, 1, Integer::sum));
    }
    var out = new ArrayList<Tree>();
    found.forEach((w, files) -> out.add(new Tree(w, w.equals(home.get()), files)));
    return List.copyOf(out);
  }

  /**
   * How the overview names checkout {@code folder} beside the session's own, {@code from}: the
   * folder's name for that one, otherwise the path from it ({@code ../x}, {@code
   * .claude/worktrees/x}) or the whole path, whichever is shorter.
   */
  public static String shown(Path folder, Path from) {
    if (folder.equals(from)) {
      return folder.getFileName() == null ? folder.toString() : folder.getFileName().toString();
    }
    try {
      var relative = from.relativize(folder).toString();
      return relative.length() < folder.toString().length() ? relative : folder.toString();
    } catch (IllegalArgumentException e) {
      return folder.toString();
    }
  }

  /** What the section's head says: the one checkout's branch, else how many there are. */
  public static String count(List<Tree> trees) {
    return trees.size() == 1 ? trees.getFirst().label() : trees.size() + " worktrees";
  }

  private static Optional<Git.Worktree> named(Path dir, String text, List<Git.Worktree> all) {
    if (text.isBlank()) {
      return Optional.empty();
    }
    try {
      return owner(dir.resolve(text).normalize(), all);
    } catch (InvalidPathException e) {
      return Optional.empty();
    }
  }

  /** The deepest checkout that holds {@code path}, as a worktree inside another is its own. */
  private static Optional<Git.Worktree> owner(Path path, List<Git.Worktree> all) {
    Git.Worktree best = null;
    for (var w : all) {
      if (path.startsWith(w.path())
          && (best == null || w.path().getNameCount() > best.path().getNameCount())) {
        best = w;
      }
    }
    return Optional.ofNullable(best);
  }
}
