package lotus.process;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The process port on pipes: each launch runs through {@link ProcessBuilder} with its output and errors merged into
 * one stream. A launch that asks for a terminal ({@link Io.Terminal}) is not started here: that is the
 * pseudo-terminal port's ({@code docs/research/pty.md}). This is what the agent's background commands run on.
 *
 * <p>Engine (OOP): owns the registry of running processes; thread-safe as {@link ProcessPort} says. {@link #stop}
 * hangs up the process and its descendants and kills what is left after {@link #GRACE_MS} milliseconds.
 */
public final class PipeProcesses implements ProcessPort {

    /** How long a stopped process may take to end before it is killed. */
    static final long GRACE_MS = 2000;

    private record Entry(Process process, Launch launch) {
    }

    private final Map<ProcessId, Entry> running = new LinkedHashMap<>(); // guarded by this, in start order
    private final Set<ProcessId> stopping = ConcurrentHashMap.newKeySet();

    /** A port with nothing running yet. */
    public PipeProcesses() {
    }

    @Override
    public void run(ProcessId id, Launch launch, Consumer<? super ProcessEvent> emit) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(launch, "launch");
        Objects.requireNonNull(emit, "emit");
        if (launch.io() instanceof Io.Terminal) {
            emit.accept(new ProcessEvent.Ended(id, new Exit.NotStarted("Terminals run on the pseudo-terminal port")));
            return;
        }
        Process p;
        synchronized (this) {
            if (running.containsKey(id)) {
                throw new IllegalStateException(id.value() + " is running already");
            }
            try {
                var pb = new ProcessBuilder(launch.command()).directory(launch.directory().toFile())
                        .redirectErrorStream(true);
                pb.environment().putAll(launch.environment());
                p = pb.start();
            } catch (IOException | RuntimeException e) {
                emit.accept(new ProcessEvent.Ended(id, new Exit.NotStarted(String.valueOf(e.getMessage()))));
                return;
            }
            running.put(id, new Entry(p, launch));
        }
        Exit exit;
        try {
            emit.accept(new ProcessEvent.Started(id, Math.max(1, p.pid())));
            try (InputStream in = p.getInputStream()) {
                var buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    if (n > 0) {
                        emit.accept(new ProcessEvent.Output(id, java.util.Arrays.copyOf(buffer, n)));
                    }
                }
            } catch (IOException e) {
                // the process went away
            }
            int code = p.waitFor();
            boolean stopped = stopping.remove(id);
            exit = stopped && code > 128 ? new Exit.Killed(code - 128) : stopped && code != 0 ? new Exit.Killed(15)
                    : new Exit.Exited(code);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
            exit = new Exit.Killed(9);
        } finally {
            synchronized (this) {
                running.remove(id);
            }
        }
        emit.accept(new ProcessEvent.Ended(id, exit));
    }

    @Override
    public void write(ProcessId id, byte[] bytes) throws IOException {
        Entry e;
        synchronized (this) {
            e = running.get(id);
        }
        if (e == null) {
            throw new IOException(id.value() + " is not running");
        }
        var out = e.process().getOutputStream();
        out.write(bytes);
        out.flush();
    }

    @Override
    public void resize(ProcessId id, WindowSize size) {
        // pipes have no size
    }

    @Override
    public void stop(ProcessId id) {
        Entry e;
        synchronized (this) {
            e = running.get(id);
        }
        if (e == null || !stopping.add(id)) {
            return;
        }
        var p = e.process();
        p.descendants().forEach(ProcessHandle::destroy);
        p.destroy();
        Thread.ofVirtual().start(() -> {
            try {
                if (!p.waitFor(GRACE_MS, TimeUnit.MILLISECONDS)) {
                    p.descendants().forEach(ProcessHandle::destroyForcibly);
                    p.destroyForcibly();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
    }

    @Override
    public synchronized List<Running> running() {
        var out = new ArrayList<Running>();
        running.forEach((id, e) -> out.add(new Running(id, Math.max(1, e.process().pid()), e.launch())));
        return List.copyOf(out);
    }
}
