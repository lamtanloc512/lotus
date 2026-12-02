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

    private final String command;
    private final int exit;

    /**
     * @param args   the arguments git ran with (after {@code git})
     * @param exit   its exit code, or -1 when it did not run
     * @param reason what went wrong: git's standard error, or ours
     * @param cause  what was thrown, if anything
     */
    public GitException(List<String> args, int exit, String reason, Throwable cause) {
        super(reason.strip().isEmpty() ? "git " + String.join(" ", args) + " failed (exit " + exit + ")" : reason.strip(),
                cause);
        this.command = "git " + String.join(" ", args);
        this.exit = exit;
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
