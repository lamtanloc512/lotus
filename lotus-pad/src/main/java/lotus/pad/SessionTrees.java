package lotus.pad;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.agent.FileChange;
import lotus.agent.Session;

/**
 * The git worktrees a session works in, each with its branch, for the Overview: the one its folder is in first, then
 * every other checkout of the same repository it named in a command or a tool's path, in the order it first did, then
 * those it only changed files in. Pure: git's list of worktrees comes from {@link Projects}.
 *
 * <p>Laws ({@code SessionTreesLawsTest}): the session's own checkout is always there and first; every tree is one of
 * the repository's, named once; a session that names no other checkout works in its own alone; more items never take
 * a tree away; the files counted add up to the changes inside the repository's checkouts.
 */
final class SessionTrees {

    private static final Pattern WORD = Pattern.compile("[^\\s'\"`;&|()<>=\\\\]+");

    private SessionTrees() {
    }

    /**
     * A checkout the session works in.
     *
     * @param worktree the checkout and its branch
     * @param home     whether the session's folder is in it
     * @param files    how many files the session changed in it
     */
    record Tree(Projects.Worktree worktree, boolean home, int files) {
    }

    /**
     * The checkouts session {@code s}, working in {@code root}, works in among {@code git}'s; none when {@code root} is
     * not in one of them.
     */
    static List<Tree> of(Session s, Path root, Projects.Git git) {
        var dir = root.toAbsolutePath().normalize();
        var home = owner(dir, git);
        if (home.isEmpty()) {
            return List.of();
        }
        var found = new LinkedHashMap<Path, Integer>();
        found.put(home.get().path(), 0);
        for (var item : s.items()) {
            if (item instanceof Session.Tool tool) {
                named(dir, tool.path(), git).ifPresent(w -> found.putIfAbsent(w.path(), 0));
                var words = WORD.matcher(tool.input());
                while (words.find()) {
                    var word = words.group();
                    if (word.contains("/") || word.startsWith("..")) {
                        named(dir, word, git).ifPresent(w -> found.putIfAbsent(w.path(), 0));
                    }
                }
            }
        }
        for (Map.Entry<String, FileChange> e : s.changes().entrySet()) {
            named(dir, e.getKey(), git).ifPresent(w -> found.merge(w.path(), 1, Integer::sum));
        }
        var out = new ArrayList<Tree>();
        for (var e : found.entrySet()) {
            var w = git.worktrees().stream().filter(x -> x.path().equals(e.getKey())).findFirst().orElseThrow();
            out.add(new Tree(w, w.equals(home.get()), e.getValue()));
        }
        return List.copyOf(out);
    }

    /**
     * The repository {@code root} is in, among those {@code projects} knows of: the one whose checkout holding it is the
     * deepest, as a repository inside another's folder is its own (a project inside a home folder that is a repository
     * too).
     */
    static Optional<Projects.Git> repo(Path root, Projects.State projects) {
        var dir = root.toAbsolutePath().normalize();
        Projects.Git best = null;
        int depth = -1;
        for (var g : projects.git().values()) {
            var w = owner(dir, g);
            if (w.isPresent() && w.get().path().getNameCount() > depth) {
                best = g;
                depth = w.get().path().getNameCount();
            }
        }
        return Optional.ofNullable(best);
    }

    /** The checkout {@code root} is in, with its branch, among the repositories {@code projects} knows of. */
    static Optional<Projects.Worktree> home(Path root, Projects.State projects) {
        var dir = root.toAbsolutePath().normalize();
        return repo(dir, projects).flatMap(g -> owner(dir, g));
    }

    /**
     * How the Overview names checkout {@code folder} beside the session's own, {@code from}: the folder's name for that
     * one, otherwise the path from it ({@code ../x}, {@code .claude/worktrees/x}) or the whole path, whichever is
     * shorter.
     */
    static String shown(Path folder, Path from) {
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

    /** The checkout of {@code git} that {@code text}, a path read from {@code dir}, is in, if it names a real one. */
    private static Optional<Projects.Worktree> named(Path dir, String text, Projects.Git git) {
        if (text.isBlank()) {
            return Optional.empty();
        }
        try {
            return owner(dir.resolve(text).normalize(), git);
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    /** The checkout {@code path} is in: the deepest one that holds it, as a worktree inside another is its own. */
    private static Optional<Projects.Worktree> owner(Path path, Projects.Git git) {
        Projects.Worktree best = null;
        for (var w : git.worktrees()) {
            if (path.startsWith(w.path()) && (best == null || w.path().getNameCount() > best.path().getNameCount())) {
                best = w;
            }
        }
        return Optional.ofNullable(best);
    }
}
