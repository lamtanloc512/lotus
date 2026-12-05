package lotus.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Watches the UI thread: times every phase a host reports through {@link Probe}, and when one piece of work holds
 * the thread longer than {@link #STALL_MS}, logs what it is (the phase and its subject, such as
 * {@code update Code.Hovered}) with the thread's stack, once when the stall is found and again every
 * {@link #AGAIN_MS} while it lasts, then how long it took when it ends. Commands slower than
 * {@link #SLOW_COMMAND_MS} are logged too. {@link #summary()} says where the time went. An event or frame that
 * begins inside other work is the system's own loop ({@link #REENTRANT}) and is not a stall of that work.
 *
 * <p>Engine (OOP): {@link #begin} and {@link #end} are called on the watched thread; {@link #check} on the
 * watchdog's own daemon thread (or a test's); {@link #command} and {@link #summary} from any thread. The
 * per-phase cost is two clock reads and one small allocation. The summary is logged when the process exits.
 */
public final class Watchdog implements Probe, AutoCloseable {

    /** A piece of work this long on the UI thread is a stall. */
    public static final long STALL_MS = 250;

    /** While a stall lasts, its stack is logged again this often. */
    public static final long AGAIN_MS = 5_000;

    /**
     * Phases that begin only when the system hands the thread an event: one that begins inside another phase means
     * the system ran a loop of its own in there (a window drag, a live resize, a zoom), so the thread is not stuck.
     * The stall clock starts again when such a phase begins, and again when it ends and the outer work goes on.
     */
    static final java.util.Set<String> REENTRANT = java.util.Set.of("event", "frame");

    /** A command this long is logged. */
    public static final long SLOW_COMMAND_MS = 3_000;

    /** How many of the slowest pieces of work {@link #summary} lists. */
    public static final int SLOWEST = 12;

    /** The work in hand: since when the outermost phase runs, and the innermost phase and subject. */
    private record Busy(long since, String phase, String subject, long serial) {
    }

    /** One slow piece of work, for the summary. */
    private record Slow(long millis, String phase, String subject, String at) {
    }

    private final Thread watched;
    private final LongSupplier clock;
    private final Consumer<String> log;
    private final String[] phases = new String[32];
    private final String[] subjects = new String[32];
    private final long[] starts = new long[32];
    private final boolean[] reentered = new boolean[32];
    private int depth;
    private long serials;
    private volatile Busy busy;
    private Busy reported; // watchdog thread only
    private long reportedAt; // watchdog thread only
    private final Map<String, long[]> stats = new HashMap<>(); // phase -> count, total, max, over 16, over 50, over 250 ms
    private final List<Slow> slowest = new ArrayList<>(); // slowest first
    private volatile boolean closed;

    private Watchdog(Thread watched, LongSupplier clock, Consumer<String> log) {
        this.watched = Objects.requireNonNull(watched, "watched");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.log = Objects.requireNonNull(log, "log");
    }

    /**
     * Watches the calling thread, checking it every 50 ms from a daemon thread, and logs to {@link Report}.
     * Off when the system property {@code lotus.watchdog} is {@code false}: then {@link Probe#NONE}.
     */
    public static Probe start() {
        if ("false".equals(System.getProperty("lotus.watchdog"))) {
            return NONE;
        }
        var dog = new Watchdog(Thread.currentThread(), System::nanoTime, Report::line);
        Thread.ofPlatform().daemon().name("lotus-watchdog").start(() -> {
            while (!dog.closed) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    return;
                }
                dog.check();
            }
        });
        current = dog;
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
                Report.line("where the UI thread's time went:\n" + dog.summary().stripTrailing()), "lotus-watchdog-summary"));
        return dog;
    }

    /** A watchdog with no thread of its own: a test calls {@link #check()} with its own {@code clock} (nanoseconds). */
    public static Watchdog manual(Thread watched, LongSupplier clock, Consumer<String> log) {
        return new Watchdog(watched, clock, log);
    }

    private static volatile Watchdog current;

    /** The summary of the watchdog {@link #start()} made last, or a line saying there is none. */
    public static String summaryOfCurrent() {
        var dog = current;
        return dog == null ? "No watchdog is running.\n" : dog.summary();
    }

    @Override
    public void begin(String phase, String subject) {
        if (depth >= phases.length) {
            depth++;
            return;
        }
        long now = clock.getAsLong();
        boolean again = depth > 0 && REENTRANT.contains(phase);
        phases[depth] = phase;
        subjects[depth] = subject;
        starts[depth] = now;
        reentered[depth] = again;
        depth++;
        var outer = busy;
        boolean fresh = depth == 1 || outer == null || again;
        busy = new Busy(fresh ? now : outer.since(), phase, subject, fresh ? ++serials : outer.serial());
    }

    @Override
    public void end() {
        if (depth == 0) {
            return;
        }
        depth--;
        if (depth >= phases.length) {
            return;
        }
        long nanos = clock.getAsLong() - starts[depth];
        record(phases[depth], subjects[depth], nanos);
        var was = busy;
        if (depth == 0 || was == null) {
            busy = null;
        } else if (reentered[depth]) {
            busy = new Busy(clock.getAsLong(), phases[depth - 1], subjects[depth - 1], ++serials);
        } else {
            busy = new Busy(was.since(), phases[depth - 1], subjects[depth - 1], was.serial());
        }
    }

    @Override
    public void command(String subject, long nanos) {
        record("command", subject, nanos);
        if (nanos >= SLOW_COMMAND_MS * 1_000_000) {
            log.accept(String.format(Locale.ROOT, "slow command: %s took %.1f s", subject, nanos / 1e9));
        }
    }

    /** Looks at the watched thread once: logs a stall that began, goes on, or ended. Watchdog thread only. */
    public void check() {
        long now = clock.getAsLong();
        var work = busy;
        if (reported != null && (work == null || work.serial() != reported.serial())) {
            log.accept(String.format(Locale.ROOT, "the UI thread is free again after %d ms (%s %s)",
                    (now - reported.since()) / 1_000_000, reported.phase(), reported.subject()));
            reported = null;
        }
        if (work == null || now - work.since() < STALL_MS * 1_000_000) {
            return;
        }
        boolean first = reported == null;
        if (first || now - reportedAt >= AGAIN_MS * 1_000_000) {
            reported = work;
            reportedAt = now;
            var trace = new StringBuilder();
            for (var frame : watched.getStackTrace()) {
                trace.append("\n\tat ").append(frame);
            }
            log.accept(String.format(Locale.ROOT, "the UI thread %s for %d ms in %s %s%s",
                    first ? "has been busy" : "is still busy", (now - work.since()) / 1_000_000, work.phase(),
                    work.subject(), trace));
        }
    }

    private void record(String phase, String subject, long nanos) {
        long millis = nanos / 1_000_000;
        synchronized (stats) {
            var s = stats.computeIfAbsent(phase, p -> new long[6]);
            s[0]++;
            s[1] += nanos;
            s[2] = Math.max(s[2], nanos);
            s[3] += millis >= 16 ? 1 : 0;
            s[4] += millis >= 50 ? 1 : 0;
            s[5] += millis >= 250 ? 1 : 0;
            if (millis >= 16 && (slowest.size() < SLOWEST || millis > slowest.getLast().millis())) {
                slowest.add(new Slow(millis, phase, subject, java.time.LocalTime.now().withNano(0).toString()));
                slowest.sort(Comparator.comparingLong(Slow::millis).reversed());
                if (slowest.size() > SLOWEST) {
                    slowest.removeLast();
                }
            }
        }
    }

    /** How many times {@code phase} ran, and how many of those took 250 ms or more. */
    public long[] counts(String phase) {
        synchronized (stats) {
            var s = stats.get(phase);
            return s == null ? new long[] {0, 0} : new long[] {s[0], s[5]};
        }
    }

    /** Where the UI thread's time went: each phase's count, mean, worst and slow counts, then the slowest work. */
    public String summary() {
        var out = new StringBuilder("phase      count     mean ms    max ms   >=16ms   >=50ms  >=250ms\n");
        synchronized (stats) {
            stats.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
                var s = e.getValue();
                out.append(String.format(Locale.ROOT, "%-9s %6d %11.2f %9.1f %8d %8d %8d%n", e.getKey(), s[0],
                        s[0] == 0 ? 0 : s[1] / 1e6 / s[0], s[2] / 1e6, s[3], s[4], s[5]));
            });
            if (!slowest.isEmpty()) {
                out.append("slowest:\n");
                for (var e : slowest) {
                    out.append(String.format(Locale.ROOT, "  %6d ms  %-8s %s at %s%n", e.millis(), e.phase(), e.subject(),
                            e.at()));
                }
            }
        }
        return out.toString();
    }

    @Override
    public void close() {
        closed = true;
    }
}
