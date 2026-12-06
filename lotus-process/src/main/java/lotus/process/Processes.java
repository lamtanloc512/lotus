package lotus.process;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * One process port over two: launches on a terminal go to the pseudo-terminal port, launches on pipes to the pipe
 * port, and the registry lists both. An id is one process across the two.
 *
 * <p>Engine (OOP): holds the two ports; thread-safe as they are.
 */
public final class Processes implements ProcessPort, AutoCloseable {

    private final ProcessPort terminals;
    private final ProcessPort pipes;

    /** Terminals on {@code terminals}, pipes on {@code pipes}. */
    public Processes(ProcessPort terminals, ProcessPort pipes) {
        this.terminals = Objects.requireNonNull(terminals, "terminals");
        this.pipes = Objects.requireNonNull(pipes, "pipes");
    }

    /** This machine's processes: pseudo-terminals where the system has them, pipes everywhere. */
    public static Processes local() {
        return new Processes(new PtyProcesses(), new PipeProcesses());
    }

    @Override
    public void run(ProcessId id, Launch launch, Consumer<? super ProcessEvent> emit) {
        Objects.requireNonNull(id, "id");
        if (isRunning(id)) {
            throw new IllegalStateException(id.value() + " is running already");
        }
        (launch.io() instanceof Io.Terminal ? terminals : pipes).run(id, launch, emit);
    }

    private boolean isRunning(ProcessId id) {
        return running().stream().anyMatch(r -> r.id().equals(id));
    }

    private ProcessPort owner(ProcessId id) {
        return terminals.running().stream().anyMatch(r -> r.id().equals(id)) ? terminals : pipes;
    }

    @Override
    public void write(ProcessId id, byte[] bytes) throws IOException {
        owner(id).write(id, bytes);
    }

    @Override
    public void resize(ProcessId id, WindowSize size) {
        owner(id).resize(id, size);
    }

    @Override
    public void stop(ProcessId id) {
        owner(id).stop(id);
    }

    /** How long {@link #close} waits for processes to end after hanging them up. */
    static final java.time.Duration CLOSE_GRACE = java.time.Duration.ofSeconds(3);

    /**
     * Ends every process on either port with its descendants ({@link ProcessPort#stopAll}). Idempotent; any thread;
     * blocks for {@link #CLOSE_GRACE} at most; the app calls it once, as it quits.
     */
    @Override
    public void close() {
        stopAll(CLOSE_GRACE);
    }

    @Override
    public List<Running> running() {
        var all = new ArrayList<>(terminals.running());
        all.addAll(pipes.running());
        return List.copyOf(all);
    }
}
