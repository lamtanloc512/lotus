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
        return Optional.ofNullable(head.get(path));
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
        throw nope();
    }

    @Override
    public void stage(Path r, List<String> paths) {
        throw nope();
    }

    @Override
    public void unstage(Path r, List<String> paths) {
        throw nope();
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
    public void removeWorktree(Path r, Path at, boolean force) {
        throw nope();
    }
}
