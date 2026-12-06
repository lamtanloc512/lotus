package lotus.process;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Processes as the app sees them: started under an id the caller picks, given input, resized, stopped, and
 * listed while they run. One registry serves both the terminal panel and the agent's background commands.
 * The real one runs processes on pseudo-terminals through the Foreign Function API
 * ({@code docs/research/pty.md}); tests use a scripted one.
 *
 * <p>Thread-safe: {@link #run} blocks the thread that calls it (a {@code Cmd.stream}'s), while the other
 * methods may be called from any thread.
 *
 * <p>Laws:
 * <ol>
 *   <li>A run's events fold through {@link ProcessState#step} without error, and the result is
 *       {@link ProcessState#ended()}.</li>
 *   <li>An id is in {@link #running()} exactly between its {@code Started} and its {@code Ended}.</li>
 *   <li>{@code stop} twice is {@code stop} once, and {@code stop} on an id not running does nothing.</li>
 * </ol>
 */
public interface ProcessPort {

    /**
     * Starts {@code launch} as {@code id} and blocks until it ends, emitting the events of the
     * {@link ProcessEvent} protocol in order, from one thread at a time. A launch that cannot start emits
     * only {@code Ended(id, NotStarted(reason))}.
     *
     * @throws IllegalStateException if {@code id} is running already; nothing is emitted then
     */
    void run(ProcessId id, Launch launch, Consumer<? super ProcessEvent> emit);

    /**
     * Sends {@code bytes} to the process's input: a terminal's keys.
     *
     * @throws IOException if {@code id} is not running or its input is closed
     */
    void write(ProcessId id, byte[] bytes) throws IOException;

    /** Gives the terminal of {@code id} its new size. Ignored for pipes and for ids not running. */
    void resize(ProcessId id, WindowSize size);

    /**
     * Hangs up the process and everything it started, and kills what is left after a grace period. Returns
     * at once; its run then ends with {@code Ended}. Idempotent; ignored for ids not running.
     */
    void stop(ProcessId id);

    /** The processes started and not yet ended, in start order. */
    List<Running> running();

    /**
     * Ends every running process and everything each started, for good: hangs them up, waits up to {@code grace}
     * for their runs to end, then kills what is left (the processes and the descendants seen before the hang-up).
     * On return no process this port ran is alive unless the system refused to end it. Callable from any thread and
     * more than once; blocks the caller for {@code grace} at most plus the kills.
     */
    default void stopAll(java.time.Duration grace) {
        var family = new java.util.ArrayList<ProcessHandle>();
        var snapshot = running();
        for (var r : snapshot) {
            ProcessHandle.of(r.pid()).ifPresent(h -> {
                h.descendants().forEach(family::add);
                family.add(h);
            });
        }
        snapshot.forEach(r -> stop(r.id()));
        long until = System.nanoTime() + grace.toNanos();
        while (!running().isEmpty() && System.nanoTime() < until) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        family.forEach(ProcessHandle::destroyForcibly);
        until = System.nanoTime() + grace.toNanos();
        for (var h : family) {
            try {
                h.onExit().get(Math.max(1, until - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException keptBySystem) {
            }
        }
    }

    /**
     * A process in the registry. Value.
     *
     * @param id     the caller's name for it
     * @param pid    the operating system's process id
     * @param launch what was started
     */
    record Running(ProcessId id, long pid, Launch launch) {
        /**
         * @throws IllegalArgumentException if {@code pid} is below 1
         */
        public Running {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(launch, "launch");
            if (pid < 1) {
                throw new IllegalArgumentException("A pid is 1 or more, not " + pid + " for " + id.value());
            }
        }
    }

    /** Runs nothing: every launch ends at once as not started, and nothing is ever running. */
    ProcessPort NONE = new ProcessPort() {
        @Override
        public void run(ProcessId id, Launch launch, Consumer<? super ProcessEvent> emit) {
            emit.accept(new ProcessEvent.Ended(id, new Exit.NotStarted("No processes here")));
        }

        @Override
        public void write(ProcessId id, byte[] bytes) throws IOException {
            throw new IOException("Process " + id.value() + " is not running: no processes here");
        }

        @Override
        public void resize(ProcessId id, WindowSize size) {
        }

        @Override
        public void stop(ProcessId id) {
        }

        @Override
        public List<Running> running() {
            return List.of();
        }
    };
}
