package lotus.core;

import java.time.Duration;
import java.time.Instant;

/**
 * Marks along a launch, each timed from the process's start. Silent unless the system property {@code lotus.startup}
 * is set: {@code report} writes each mark on standard error as {@code startup <ms> <what>}; {@code exit} does the same
 * and asks the host to quit after its first frame, so a script can time launches one after another. The start is
 * {@code lotus.startup.from} (milliseconds since the epoch, as the launching script read its clock) when given, since
 * the system may know a process's start only to the second; otherwise the process's own start.
 * <p>Engine (OOP): one per process; every method may be called from any thread.
 */
public final class Startup {
    private static final String MODE = System.getProperty("lotus.startup", "");
    private static final Instant BEGAN = began();

    private Startup() {}

    /** Writes {@code what} with the milliseconds since the start, when marks are on. */
    public static void mark(String what) {
        if (!MODE.isEmpty()) {
            System.err.println("startup " + Duration.between(BEGAN, Instant.now()).toMillis() + " " + what);
        }
    }

    /** {@code true} if the host should quit once its first frame is drawn. */
    public static boolean exitAfterFirstFrame() {
        return MODE.equals("exit");
    }

    private static Instant began() {
        try {
            return Instant.ofEpochMilli(Long.parseLong(System.getProperty("lotus.startup.from", "")));
        } catch (NumberFormatException none) {
            return ProcessHandle.current().info().startInstant().orElse(Instant.now());
        }
    }
}
