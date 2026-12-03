package lotus.core;

import java.io.PrintStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.List;
import lotus.api.Fault;

/**
 * The process's diagnostic log: timestamped lines on standard error (which the packaged app sends to its log
 * file), the newest {@link #KEPT} of them also kept for "Copy Diagnostics", and faults told once per
 * {@link FaultLog} rather than on every frame.
 *
 * <p>Engine (OOP): one per process, thread-safe; every method may be called from any thread.
 */
public final class Report {

    /** How many recent lines {@link #recent()} keeps. */
    public static final int KEPT = 400;

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final Object LOCK = new Object();
    private static final ArrayDeque<String> RECENT = new ArrayDeque<>();
    private static final long ORIGIN = System.nanoTime();
    private static FaultLog faults = FaultLog.EMPTY;
    private static PrintStream out = System.err;

    private Report() {
    }

    /** Writes {@code text} (one or more lines) with the time in front of its first line. */
    public static void line(String text) {
        var stamped = STAMP.format(LocalDateTime.now()) + " lotus: " + text;
        synchronized (LOCK) {
            out.println(stamped);
            out.flush();
            RECENT.addLast(stamped);
            while (RECENT.size() > KEPT) {
                RECENT.removeFirst();
            }
        }
    }

    /**
     * Logs {@code fault}: its first time with the whole stack, then a line on its 2nd, 4th, 8th... time, and the
     * stack again once it has been quiet for {@link FaultLog#QUIET} seconds.
     *
     * @return whether the fault was told (a program should show it now)
     */
    public static boolean fault(Fault fault) {
        FaultLog.Noted noted;
        synchronized (LOCK) {
            noted = faults.note(fault, (System.nanoTime() - ORIGIN) / 1e9);
            faults = noted.log();
        }
        if (noted.tell()) {
            line(fault.summary() + (noted.count() > 1 ? " (" + noted.count() + " times so far)" : "") + "\n"
                    + fault.trace().stripTrailing());
        } else if (FaultLog.loud(noted.count())) {
            line(fault.summary() + " (again, " + noted.count() + " times so far)");
        }
        return noted.tell();
    }

    /** The newest lines, oldest first. */
    public static List<String> recent() {
        synchronized (LOCK) {
            return List.copyOf(RECENT);
        }
    }

    /** Sends the log to {@code stream} instead of standard error (tests). */
    public static void to(PrintStream stream) {
        synchronized (LOCK) {
            out = java.util.Objects.requireNonNull(stream, "stream");
        }
    }

    /**
     * Makes every thread that ends with an uncaught exception, virtual threads included, leave a timestamped line
     * with its stack instead of dying silently. Idempotent.
     */
    public static void catchUncaught() {
        Thread.setDefaultUncaughtExceptionHandler((thread, error) ->
                fault(Fault.of(Fault.Phase.THREAD, thread.getName().isEmpty() ? thread.toString() : thread.getName(), error)));
    }
}
