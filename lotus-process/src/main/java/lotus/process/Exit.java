package lotus.process;

import java.util.Objects;

/** How a process ended: it exited with a code, a signal killed it, or it never started. Value; closed set. */
public sealed interface Exit permits Exit.Exited, Exit.Killed, Exit.NotStarted {

    /**
     * It exited with {@code code}. Any int: exit codes are 32-bit on Windows.
     *
     * @param code the exit code
     */
    record Exited(int code) implements Exit {
    }

    /**
     * Signal {@code signal} killed it (POSIX only).
     *
     * @param signal the signal's number, 1 or more
     */
    record Killed(int signal) implements Exit {
        /**
         * @throws IllegalArgumentException if {@code signal} is below 1
         */
        public Killed {
            if (signal < 1) {
                throw new IllegalArgumentException("A signal is 1 or more, not " + signal);
            }
        }
    }

    /**
     * It could not start.
     *
     * @param reason why, for the user
     */
    record NotStarted(String reason) implements Exit {
        public NotStarted {
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** Whether the process succeeded: true only for {@code Exited(0)}. */
    default boolean success() {
        return switch (this) {
            case Exited(int code) -> code == 0;
            case Killed _, NotStarted _ -> false;
        };
    }

    /**
     * Decodes a POSIX {@code waitpid} status as {@code <sys/wait.h>} lays it out on macOS and Linux. The low
     * seven bits are 0 for an exit (the code is the next byte) and 0x7f for a stop; anything else is the
     * signal that killed the process. The core-dump bit 0x80 is ignored.
     *
     * @throws IllegalArgumentException for a stopped status: the port waits without {@code WUNTRACED}, so
     *                                  one is a bug
     */
    static Exit ofWaitStatus(int status) {
        int low = status & 0x7f;
        if (low == 0) {
            return new Exited((status >> 8) & 0xff);
        }
        if (low == 0x7f) {
            throw new IllegalArgumentException("Wait status 0x" + Integer.toHexString(status)
                    + " is a stopped process, signal " + ((status >> 8) & 0xff));
        }
        return new Killed(low);
    }
}
