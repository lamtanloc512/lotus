package lotus.git;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Git as the editor sees it: read a working tree's state, a file's base text, patches and blame, and change the
 * index, commits, branches and worktrees. The real one runs the git command line installed on the machine and
 * reads its output with {@link Git}'s parsers; tests use a scripted one. Every method may block (git runs as a
 * process), so views reach it only from commands ({@code Cmd.perform}), off the UI thread; any thread may call it.
 *
 * <p>{@code root} is a working tree's top folder, as {@link #root} finds it: the main checkout or a linked
 * worktree. Paths are relative to it, with {@code /}. Reads take no lock in the repository, so they never get in
 * the way of git run by the user or an agent; writes are serialized per repository.
 *
 * <p>Failures are {@link GitException}s carrying git's own message (a merge conflict, a lock another git holds,
 * nothing to commit), which the editor shows as is.
 */
public interface GitPort {

    /** Whether git is installed (on macOS, not only the stub that asks to install the command line tools). */
    boolean available();

    /**
     * The top folder of the working tree {@code folder} is in ({@code git rev-parse --show-toplevel}), or nothing
     * outside a repository or without git. Git resolves symbolic links, so compare it with {@code toRealPath()}.
     */
    Optional<Path> root(Path folder) throws IOException;

    /** The working tree's branch and changed files ({@link Git.Args#STATUS}). Untracked folders are one entry. */
    Git.Status status(Path root) throws IOException;

    /**
     * {@link #status(Path)}, with the ignored files and folders as {@link Git.Ignored} entries when {@code ignored}
     * (the folder panel dims them). A port that cannot tell leaves them out.
     */
    default Git.Status status(Path root, boolean ignored) throws IOException {
        return status(root);
    }

    /** The local and remote branches ({@link Git.Args#BRANCHES}), by name. */
    List<Git.Branch> branches(Path root) throws IOException;

    /** The repository's checkouts ({@link Git.Args#WORKTREES}), the main one first. */
    List<Git.Worktree> worktrees(Path root) throws IOException;

    /**
     * {@code path}'s text in {@code rev}, as a checkout would write it ({@link Git.Args#show}), or nothing when it is
     * not there (a new file).
     */
    Optional<String> show(Path root, Git.Rev rev, String path) throws IOException;

    /** {@code path}'s changes between the two versions {@code compare} names ({@link Git.Args#diff}). */
    Patch diff(Path root, Git.Compare compare, String path, int context) throws IOException;

    /**
     * The commit of each line of {@code text}, the buffer's text of {@code path}, unsaved edits included
     * ({@link Git.Args#blame}); lines not committed yet have an all-zero object id.
     */
    List<Git.Commit> blame(Path root, String path, String text) throws IOException;

    /** The repository's remotes ({@link Git.Args#REMOTES}), by name; none when it has none. */
    List<Git.Remote> remotes(Path root) throws IOException;

    /**
     * The commits that changed {@code path}, newest first, at most {@link Git#HISTORY_LIMIT} of them
     * ({@link Git.Args#history}); none before the first commit or for a file git never had.
     */
    List<Git.Commit> history(Path root, String path) throws IOException;

    /**
     * The last commits of HEAD, newest first, at most {@link Git#HISTORY_LIMIT} of them ({@link Git.Args#LOG}); none
     * before the first commit.
     */
    List<Git.Commit> log(Path root) throws IOException;

    /** The files commit {@code oid} changed against its first parent ({@link Git.Args#touched}). */
    List<Git.Touched> touched(Path root, String oid) throws IOException;

    /** Stages {@code paths} as they are on disk, deletions included ({@code git add -A}). */
    void stage(Path root, List<String> paths) throws IOException;

    /** Takes {@code paths} out of the index, back to HEAD ({@code git restore --staged}); the files stay. */
    void unstage(Path root, List<String> paths) throws IOException;

    /**
     * Throws away changes on disk that are not staged: each of {@code tracked} goes back to what the index holds
     * ({@code git restore --worktree}), each of {@code untracked} is deleted ({@code git clean -f -d}). It cannot be
     * undone.
     */
    void discard(Path root, List<String> tracked, List<String> untracked) throws IOException;

    /** What {@link #apply} does with a patch. */
    enum Apply {
        /** Adds it to the index: stage a hunk ({@code git apply --cached}). */
        STAGE,
        /** Takes it out of the index: unstage a hunk ({@code git apply --cached -R}). */
        UNSTAGE,
        /** Takes it back in the working tree: discard a hunk ({@code git apply -R}). */
        DISCARD
    }

    /** Applies {@code patch}, part of {@code path}'s changes (some of a diff's hunks), as {@code how} says. */
    void apply(Path root, String path, Patch patch, Apply how) throws IOException;

    /**
     * Commits what is staged with {@code message}, or rewrites the last commit with {@code amend} (keeping its message
     * when {@code message} is blank), running the repository's hooks, and returns the new commit's object id. Lines
     * starting with {@code #} are left out of the message, as git's editor would.
     */
    String commit(Path root, String message, boolean amend) throws IOException;

    /**
     * Checks out {@code branch} ({@code git switch}), first creating it at HEAD with {@code create}. Fails, changing
     * nothing, when local changes would be overwritten.
     */
    void switchTo(Path root, String branch, boolean create) throws IOException;

    /**
     * Sends {@code branch} to {@code remote} and makes it the branch's upstream ({@code git push --set-upstream}), with
     * the user's own credentials as git finds them (a helper, an agent); it never asks, so a push that needs a password
     * or a passphrase typed fails with git's message.
     */
    void push(Path root, String remote, String branch) throws IOException;

    /** Asks every remote for what it has ({@code git fetch --all --prune}), never asking for a password. */
    void fetch(Path root) throws IOException;

    /** Brings the upstream's commits in when no merge is needed ({@code git pull --ff-only}); fails otherwise. */
    void pull(Path root) throws IOException;

    /**
     * Brings the upstream's commits in, with {@code rebase} putting the branch's own on top of them
     * ({@code git pull --rebase}); without, as {@link #pull(Path)}. A rebase that conflicts stops there, as git does.
     */
    default void pull(Path root, boolean rebase) throws IOException {
        if (rebase) {
            throw unsupported(Git.Args.PULL_REBASE);
        }
        pull(root);
    }

    /**
     * Sends {@code branch} to {@code remote} over what is there ({@code git push --force-with-lease}): fails, changing
     * nothing, when the remote's branch moved since it was last fetched.
     */
    default void forcePush(Path root, String remote, String branch) throws IOException {
        throw unsupported(Git.Args.forcePush(remote, branch));
    }

    /** Puts every change aside, untracked files too ({@code git stash push --include-untracked}). */
    default void stash(Path root) throws IOException {
        throw unsupported(Git.Args.STASH);
    }

    /** Brings the newest stash back and drops it ({@code git stash pop}); a conflict keeps the stash. */
    default void unstash(Path root) throws IOException {
        throw unsupported(Git.Args.STASH_POP);
    }

    /** Takes the last commit back, its changes staged ({@code git reset --soft HEAD~1}); the first commit cannot be. */
    default void uncommit(Path root) throws IOException {
        throw unsupported(Git.Args.UNCOMMIT);
    }

    private static GitException unsupported(java.util.List<String> args) {
        return new GitException(args, -1, "not supported here", null);
    }

    /**
     * Adds a worktree at {@code at} on a new branch {@code branch} started from {@code base}
     * ({@code git worktree add -b}), locked so that {@code git worktree prune} leaves it while it is in use: one per
     * agent session.
     */
    void addWorktree(Path root, Path at, String branch, String base) throws IOException;

    /**
     * Removes the worktree at {@code at} ({@code git worktree remove}; its branch stays). Without {@code force} it
     * fails when the worktree has changes not committed.
     */
    void removeWorktree(Path root, Path at, boolean force) throws IOException;

    /** No git: nothing is a repository, and anything else fails. */
    GitPort NONE = new GitPort() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public Optional<Path> root(Path folder) {
            return Optional.empty();
        }

        @Override
        public Git.Status status(Path root) throws IOException {
            throw missing();
        }

        @Override
        public List<Git.Branch> branches(Path root) throws IOException {
            throw missing();
        }

        @Override
        public List<Git.Worktree> worktrees(Path root) throws IOException {
            throw missing();
        }

        @Override
        public Optional<String> show(Path root, Git.Rev rev, String path) throws IOException {
            throw missing();
        }

        @Override
        public Patch diff(Path root, Git.Compare compare, String path, int context) throws IOException {
            throw missing();
        }

        @Override
        public List<Git.Commit> blame(Path root, String path, String text) throws IOException {
            throw missing();
        }

        @Override
        public List<Git.Remote> remotes(Path root) throws IOException {
            throw missing();
        }

        @Override
        public List<Git.Commit> history(Path root, String path) throws IOException {
            throw missing();
        }

        @Override
        public List<Git.Commit> log(Path root) throws IOException {
            throw missing();
        }

        @Override
        public List<Git.Touched> touched(Path root, String oid) throws IOException {
            throw missing();
        }

        @Override
        public void fetch(Path root) throws IOException {
            throw missing();
        }

        @Override
        public void pull(Path root) throws IOException {
            throw missing();
        }

        @Override
        public void stage(Path root, List<String> paths) throws IOException {
            throw missing();
        }

        @Override
        public void unstage(Path root, List<String> paths) throws IOException {
            throw missing();
        }

        @Override
        public void discard(Path root, List<String> tracked, List<String> untracked) throws IOException {
            throw missing();
        }

        @Override
        public void apply(Path root, String path, Patch patch, Apply how) throws IOException {
            throw missing();
        }

        @Override
        public String commit(Path root, String message, boolean amend) throws IOException {
            throw missing();
        }

        @Override
        public void switchTo(Path root, String branch, boolean create) throws IOException {
            throw missing();
        }

        @Override
        public void push(Path root, String remote, String branch) throws IOException {
            throw missing();
        }

        @Override
        public void addWorktree(Path root, Path at, String branch, String base) throws IOException {
            throw missing();
        }

        @Override
        public void removeWorktree(Path root, Path at, boolean force) throws IOException {
            throw missing();
        }

        private static GitException missing() {
            return GitException.notInstalled(List.of(), null);
        }
    };
}
