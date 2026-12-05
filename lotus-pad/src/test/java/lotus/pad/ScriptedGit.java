package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.git.Git;
import lotus.git.GitException;
import lotus.git.GitPort;
import lotus.git.Patch;

/**
 * A git that answers what a test says and counts what it was asked. {@code head} holds each file's text in HEAD by
 * its path in the repository; a file not in it is new to git. Reads of the status and of a base can be made to
 * fail, and the repository to be absent.
 */
final class ScriptedGit implements GitPort {

    final Path root;
    final Map<String, String> head = new HashMap<>();
    Git.Status status;
    boolean repository = true;
    boolean failing;
    int statusReads;
    int showReads;
    int rootReads;
    final List<String> shown = new ArrayList<>();
    /** What {@code remote -v} lists, and what {@code log} lists for each file by its path in the repository. */
    List<Git.Remote> remotes = List.of();
    final Map<String, List<Git.Commit>> history = new HashMap<>();
    /** The text of a file in a revision other than HEAD, by {@code rev:path} as {@link Git.Rev#object} writes it. */
    final Map<String, String> versions = new HashMap<>();
    /** The commit {@code blame} gives every line, or nothing to refuse it. */
    Git.Commit blamedBy;
    final List<String> asked = new ArrayList<>();
    /** Called inside {@code status}, to see how many run at once or to hold one. */
    Runnable duringStatus = () -> { };

    ScriptedGit(Path root) {
        this.root = root;
        this.status = new Git.Status(new Git.Head("1111111111111111111111111111111111111111", "main", "", 0, 0), List.of());
    }

    ScriptedGit entries(Git.Entry... entries) {
        status = new Git.Status(status.head(), List.of(entries));
        return this;
    }

    ScriptedGit commit(String oid) {
        status = new Git.Status(new Git.Head(oid, "main", "", 0, 0), status.entries());
        return this;
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public synchronized Optional<Path> root(Path folder) throws IOException {
        rootReads++;
        if (failing) {
            throw new GitException(List.of("rev-parse"), 1, "scripted failure", null);
        }
        return repository ? Optional.of(root) : Optional.empty();
    }

    @Override
    public Git.Status status(Path r) throws IOException {
        synchronized (this) {
            statusReads++;
        }
        duringStatus.run();
        if (failing) {
            throw new GitException(List.of("status"), 1, "scripted failure", null);
        }
        return status;
    }

    @Override
    public synchronized Optional<String> show(Path r, Git.Rev rev, String path) throws IOException {
        showReads++;
        shown.add(rev + ":" + path);
        if (failing) {
            throw new GitException(List.of("cat-file"), 1, "scripted failure", null);
        }
        var version = versions.get(rev.object(path));
        boolean ofACommit = rev instanceof Git.Ref(var name) && !name.equals("HEAD");
        return Optional.ofNullable(version != null ? version : ofACommit ? null : head.get(path));
    }

    @Override
    public synchronized List<Git.Remote> remotes(Path r) throws IOException {
        asked.add("remotes");
        if (failing) {
            throw new GitException(List.of("remote"), 1, "scripted failure", null);
        }
        return remotes;
    }

    @Override
    public synchronized List<Git.Commit> history(Path r, String path) throws IOException {
        asked.add("history " + path);
        if (failing) {
            throw new GitException(List.of("log"), 1, "scripted failure", null);
        }
        return history.getOrDefault(path, List.of());
    }

    /** What {@code log} lists for the whole repository, and the files each commit touched by its object id. */
    List<Git.Commit> log = List.of();
    final Map<String, List<Git.Touched>> touched = new HashMap<>();

    @Override
    public synchronized List<Git.Commit> log(Path r) throws IOException {
        asked.add("log");
        if (failing) {
            throw new GitException(List.of("log"), 1, "scripted failure", null);
        }
        return log;
    }

    @Override
    public synchronized List<Git.Touched> touched(Path r, String oid) {
        asked.add("touched " + oid);
        return touched.getOrDefault(oid, List.of());
    }

    @Override
    public synchronized void fetch(Path r) {
        asked.add("fetch");
    }

    @Override
    public synchronized void pull(Path r) {
        asked.add("pull");
    }

    @Override
    public synchronized void pull(Path r, boolean rebase) {
        asked.add(rebase ? "pull --rebase" : "pull");
    }

    @Override
    public synchronized void forcePush(Path r, String remote, String branch) {
        asked.add("push --force-with-lease " + remote + " " + branch);
    }

    @Override
    public synchronized void stash(Path r) {
        asked.add("stash");
    }

    @Override
    public synchronized void unstash(Path r) {
        asked.add("stash pop");
    }

    @Override
    public synchronized void uncommit(Path r) {
        asked.add("uncommit");
    }

    private static UnsupportedOperationException nope() {
        return new UnsupportedOperationException("not scripted");
    }

    @Override
    public List<Git.Branch> branches(Path r) {
        throw nope();
    }

    @Override
    public List<Git.Worktree> worktrees(Path r) {
        throw nope();
    }

    @Override
    public Patch diff(Path r, Git.Compare compare, String path, int context) {
        throw nope();
    }

    @Override
    public List<Git.Commit> blame(Path r, String path, String text) {
        if (blamedBy == null) {
            throw nope();
        }
        asked.add("blame " + path);
        return text.lines().map(l -> blamedBy).toList();
    }

    @Override
    public void stage(Path r, List<String> paths) {
        throw nope();
    }

    @Override
    public void unstage(Path r, List<String> paths) {
        throw nope();
    }

    /** Puts each tracked file back as {@code head} has it and deletes each untracked one, on disk. */
    @Override
    public void discard(Path r, List<String> tracked, List<String> untracked) throws IOException {
        if (failing) {
            throw nope();
        }
        asked.add("discard " + tracked + " " + untracked);
        for (var path : tracked) {
            var text = head.get(path);
            if (text != null) {
                java.nio.file.Files.writeString(r.resolve(path), text);
            }
        }
        for (var path : untracked) {
            java.nio.file.Files.deleteIfExists(r.resolve(path));
        }
    }

    @Override
    public void apply(Path r, String path, Patch patch, Apply how) {
        throw nope();
    }

    @Override
    public String commit(Path r, String message, boolean amend) {
        throw nope();
    }

    @Override
    public void switchTo(Path r, String branch, boolean create) {
        throw nope();
    }

    @Override
    public void addWorktree(Path r, Path at, String branch, String base) {
        throw nope();
    }

    @Override
    public synchronized void push(Path r, String remote, String branch) {
        asked.add("push " + remote + " " + branch);
    }

    @Override
    public void removeWorktree(Path r, Path at, boolean force) {
        throw nope();
    }
}
