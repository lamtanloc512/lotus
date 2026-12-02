package lotus.git;

import java.io.IOException;
import java.util.List;

/**
 * Git failed: it is not installed, it exited with an error (not a repository, a conflict, a lock held by another
 * git), or it printed what the parser does not read. The message is what the user should see: git's own error
 * when it gave one.
 */
public final class GitException extends IOException {

    private static final long serialVersionUID = 1L;

    /** What the user sees when there is no git to run. */
    static final String NOT_INSTALLED = "Git is not installed";

    private final String command;
    private final int exit;
    private final boolean notInstalled;

    /**
     * @param args   the arguments git ran with (after {@code git})
     * @param exit   its exit code, or -1 when it did not run
     * @param reason what went wrong: git's standard error, or ours
     * @param cause  what was thrown, if anything
     */
    public GitException(List<String> args, int exit, String reason, Throwable cause) {
        this(args, exit, reason, cause, false);
    }

    private GitException(List<String> args, int exit, String reason, Throwable cause, boolean notInstalled) {
        super(reason.strip().isEmpty() ? "git " + String.join(" ", args) + " failed (exit " + exit + ")" : reason.strip(),
                cause);
        this.command = "git " + String.join(" ", args);
        this.exit = exit;
        this.notInstalled = notInstalled;
    }

    /** The failure of a call that could not start git because there is none ({@link #notInstalled()} is true). */
    public static GitException notInstalled(List<String> args, Throwable cause) {
        return new GitException(args, -1, NOT_INSTALLED, cause, true);
    }

    /** Whether git did not run because it is not installed (or could not be started), not because it failed. */
    public boolean notInstalled() {
        return notInstalled;
    }

    /** The command that failed, for the log. */
    public String command() {
        return command;
    }

    /** Git's exit code, or -1 when it did not run. */
    public int exit() {
        return exit;
    }
}
