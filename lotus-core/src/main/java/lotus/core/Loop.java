package lotus.core;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lotus.api.Cmd;
import lotus.api.Program;
import lotus.api.Result;

/**
 * The Model-Update-View loop every host runs, with or without a window.
 *
 * <p>One {@link #frame()}:
 * <ol>
 *   <li>apply every message queued before the frame began, in order, through {@code update};</li>
 *   <li>start the commands those updates returned;</li>
 *   <li>render and lay out the new state.</li>
 * </ol>
 * A frame with no queued message does nothing: an idle host does no work.
 *
 * <p>Commands run in one of two ways, chosen at creation:
 * <ul>
 *   <li>{@link #inline}: on the calling thread during the frame, their messages queued for the next frame.
 *       Deterministic: for tests, agents and the headless host.</li>
 *   <li>{@link #background}: each on its own virtual thread; when one finishes its message is queued and
 *       {@code wake} is called (from that thread), so the host can schedule a frame.</li>
 * </ul>
 * A command that throws produces a {@link Result.Err} carrying the exception's message.
 *
 * <p>Engine (OOP): owns the state, the queue and, in background mode, an executor; close it when done.
 * {@link #send} may be called from any thread; everything else only from the host's UI thread.
 *
 * @param <S> the state type
 * @param <M> the message type
 */
public final class Loop<S, M> implements AutoCloseable {

    private final Program<S, M> program;
    private final TextMeasurer text;
    private final ConcurrentLinkedQueue<M> queue = new ConcurrentLinkedQueue<>();
    private final ExecutorService executor; // null when commands run inline
    private final Runnable wake;
    private final java.util.PriorityQueue<Timer<M>> timers = new java.util.PriorityQueue<>(); // inline mode only
    private double clock; // inline mode: virtual seconds, moved by advance()
    private long timersMade;
    private S state;
    private Size viewport;
    private Measured<M> measured;

    private Loop(Program<S, M> program, Size viewport, TextMeasurer text, ExecutorService executor, Runnable wake) {
        this.program = Objects.requireNonNull(program, "program");
        this.viewport = Objects.requireNonNull(viewport, "viewport");
        this.text = Objects.requireNonNull(text, "text");
        this.executor = executor;
        this.wake = wake;
        this.state = program.init();
        start(program.initCmd());
        this.measured = Layout.measure(program.render(state), viewport, text);
    }

    /** A loop whose commands run on the calling thread during {@link #frame()}. */
    public static <S, M> Loop<S, M> inline(Program<S, M> program, Size viewport, TextMeasurer text) {
        return new Loop<>(program, viewport, text, null, () -> { });
    }

    /**
     * A loop whose commands run on virtual threads; {@code wake} runs on a command's thread once its message is
     * queued.
     */
    public static <S, M> Loop<S, M> background(Program<S, M> program, Size viewport, TextMeasurer text,
                                               Runnable wake) {
        return new Loop<>(program, viewport, text, Executors.newVirtualThreadPerTaskExecutor(),
                Objects.requireNonNull(wake, "wake"));
    }

    /** The current state. */
    public S state() {
        return state;
    }

    /** The placed tree for the current state and viewport. */
    public Measured<M> measured() {
        return measured;
    }

    /** The viewport the tree is laid out in. */
    public Size viewport() {
        return viewport;
    }

    /** Messages waiting for the next frame. */
    public int pending() {
        return queue.size();
    }

    /** The next message {@link #frame()} would apply, if any. */
    public Optional<M> peek() {
        return Optional.ofNullable(queue.peek());
    }

    /** Queues {@code message} for the next frame. Safe from any thread. */
    public void send(M message) {
        queue.add(Objects.requireNonNull(message, "message"));
    }

    /** Lays the current state out again in {@code size}, now. */
    public void resize(Size size) {
        if (!Objects.requireNonNull(size, "size").equals(viewport)) {
            viewport = size;
            measured = Layout.measure(program.render(state), viewport, text);
        }
    }

    /**
     * Runs one frame; see the class description.
     *
     * @return {@code true} if any message was applied (and the tree laid out again)
     */
    public boolean frame() {
        int n = queue.size();
        if (n == 0) {
            return false;
        }
        Cmd<M> work = Cmd.none();
        for (int i = 0; i < n; i++) {
            var next = program.step(state, queue.poll());
            state = next.state();
            work = work.combine(next.cmd());
        }
        start(work);
        measured = Layout.measure(program.render(state), viewport, text);
        return true;
    }

    /** Stops accepting command results and shuts the command threads down. */
    @Override
    public void close() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    /** A delayed message waiting for the virtual clock, in order of time, then of creation. */
    private record Timer<M>(double due, long order, M message) implements Comparable<Timer<M>> {
        @Override
        public int compareTo(Timer<M> o) {
            return due != o.due ? Double.compare(due, o.due) : Long.compare(order, o.order);
        }
    }

    /**
     * Moves an inline loop's virtual clock on by {@code time}, queuing the delayed messages that come due, in
     * order. Background loops keep real time and ignore this.
     */
    public void advance(java.time.Duration time) {
        clock += time.toNanos() / 1e9;
        while (!timers.isEmpty() && timers.peek().due() <= clock + 1e-9) {
            queue.add(timers.poll().message());
        }
    }

    private void start(Cmd<M> cmd) {
        for (var leaf : cmd.leaves()) {
            if (leaf instanceof Cmd.After<M>(var delay, var message)) {
                if (executor == null) {
                    timers.add(new Timer<>(clock + delay.toNanos() / 1e9, timersMade++, message));
                } else {
                    executor.execute(() -> {
                        try {
                            Thread.sleep(delay);
                            queue.add(message);
                            wake.run();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt(); // the loop is closing
                        }
                    });
                }
                continue;
            }
            if (executor == null) {
                run(leaf, queue::add);
            } else {
                executor.execute(() -> run(leaf, m -> {
                    queue.add(m);
                    wake.run();
                }));
            }
        }
    }

    /** Runs one leaf, handing each message it produces to {@code out}, in order. */
    private static <M> void run(Cmd.Leaf<M> leaf, java.util.function.Consumer<M> out) {
        switch (leaf) {
            case Cmd.Perform<?, M> p -> out.accept(perform(p));
            case Cmd.After<M> _ -> throw new IllegalStateException("delays are started by start()");
            case Cmd.Stream<M>(var work, var done) -> {
                Result<Void> outcome;
                try {
                    work.run(m -> out.accept(Objects.requireNonNull(m, "a stream emitted a null message")));
                    outcome = Result.ok(null);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    outcome = Result.err("interrupted");
                } catch (Exception e) {
                    outcome = Result.err(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                }
                out.accept(Objects.requireNonNull(done.apply(outcome), "a stream's end produced a null message"));
            }
        }
    }

    private static <T, M> M perform(Cmd.Perform<T, M> p) {
        Result<T> outcome;
        try {
            outcome = Result.ok(p.work().call());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            outcome = Result.err("interrupted");
        } catch (Exception e) {
            outcome = Result.err(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
        return Objects.requireNonNull(p.toMessage().apply(outcome), "command produced a null message");
    }
}
