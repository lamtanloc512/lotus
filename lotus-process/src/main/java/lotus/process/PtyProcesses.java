package lotus.process;

import java.io.IOException;
import java.lang.foreign.AddressLayout;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * The process port on pseudo-terminals, for macOS and Linux, through the Foreign Function API alone (the recipe
 * of {@code docs/research/pty.md}): {@code posix_openpt}, then {@code posix_spawnp} with
 * {@code POSIX_SPAWN_SETSID} and file actions that open the terminal as descriptors 0, 1 and 2, so the child is a
 * session leader with the terminal as its controlling terminal (on macOS through {@code /bin/bash}, see
 * {@code controlling}). The JVM never forks.
 *
 * <p>Engine (OOP): owns the registry and, per process, the master descriptor, a wake pipe and two platform threads
 * (one reads the master with {@code poll}, one waits in {@code waitpid}; blocking native calls would pin a virtual
 * thread's carrier). Thread-safe as {@link ProcessPort} says. A launch on pipes is not started here
 * ({@link Processes} routes it to {@link PipeProcesses}); nor is anything on Windows, where
 * {@link #supported()} is false and every launch ends as not started.
 *
 * <p>Needs {@code --enable-native-access} for the module, or {@code ALL-UNNAMED} on the class path.
 */
@SuppressWarnings("restricted")
public final class PtyProcesses implements ProcessPort {

    /** How long a stopped process may take to end before its group is killed. */
    static final long GRACE_MS = 2000;

    /** How long the reader may go on after the process ended, while a stray job holds the terminal open. */
    static final long DRAIN_MS = 300;

    private static final String OS = System.getProperty("os.name", "");
    private static final boolean MAC = OS.startsWith("Mac");
    private static final boolean LINUX = OS.startsWith("Linux");

    private final Map<ProcessId, Pty> running = new LinkedHashMap<>(); // guarded by this, in start order

    /**
     * A port with nothing running yet. Its programs die with the app: when the JVM shuts down, each running
     * program's group and descendants get the hang-up a closed terminal sends.
     */
    public PtyProcesses() {
        Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name("pty-hang-up").unstarted(this::hangUpAll));
    }

    /** Sends every running program's group and descendants the hang-up signal, now. */
    void hangUpAll() {
        List<Pty> all;
        synchronized (this) {
            all = List.copyOf(running.values());
        }
        all.forEach(Pty::stop);
    }

    /** Whether this system can run terminals here: macOS or Linux, with the C library's calls found. */
    public static boolean supported() {
        return Native.LOADED.isPresent();
    }

    @Override
    public void run(ProcessId id, Launch launch, Consumer<? super ProcessEvent> emit) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(launch, "launch");
        Objects.requireNonNull(emit, "emit");
        if (!(launch.io() instanceof Io.Terminal(var size))) {
            emit.accept(new ProcessEvent.Ended(id, new Exit.NotStarted("Pipes run on the pipe port")));
            return;
        }
        var lib = Native.LOADED;
        if (lib.isEmpty()) {
            emit.accept(new ProcessEvent.Ended(id, new Exit.NotStarted("No pseudo-terminals on " + OS)));
            return;
        }
        Pty pty;
        synchronized (this) {
            if (running.containsKey(id)) {
                throw new IllegalStateException(id.value() + " is running already");
            }
            try {
                pty = lib.get().start(launch.command(), launch.directory().toString(),
                        launch.environmentOver(System.getenv()), size, id, emit);
            } catch (RuntimeException e) {
                emit.accept(new ProcessEvent.Ended(id, new Exit.NotStarted(String.valueOf(e.getMessage()))));
                return;
            }
            running.put(id, pty);
        }
        Exit exit;
        try {
            exit = pty.serve(); // Started, then Output from the reader, until the process ended and the reader drained
        } finally {
            synchronized (this) {
                running.remove(id);
            }
            pty.close();
        }
        emit.accept(new ProcessEvent.Ended(id, exit));
    }

    private synchronized Optional<Pty> find(ProcessId id) {
        return Optional.ofNullable(running.get(id));
    }

    @Override
    public void write(ProcessId id, byte[] bytes) throws IOException {
        var pty = find(id).orElseThrow(() -> new IOException(id.value() + " is not running"));
        pty.write(bytes);
    }

    @Override
    public void resize(ProcessId id, WindowSize size) {
        find(id).ifPresent(p -> p.resize(size));
    }

    @Override
    public void stop(ProcessId id) {
        find(id).ifPresent(Pty::stop);
    }

    @Override
    public synchronized List<Running> running() {
        var out = new ArrayList<Running>();
        running.forEach((id, p) -> out.add(new Running(id, p.pid, p.launch)));
        return List.copyOf(out);
    }

    // ---- one process on a terminal ---------------------------------------------------------------------------

    /** A process on a terminal: its master, its wake pipe, and the threads that serve them. */
    private static final class Pty {
        final int pid;
        final Launch launch;
        private final Native lib;
        private final int master;
        private final int wakeRead;
        private final int wakeWrite;
        private final ProcessId id;
        private final Consumer<? super ProcessEvent> emit;
        private final CompletableFuture<Integer> status = new CompletableFuture<>();
        private final CompletableFuture<Void> drained = new CompletableFuture<>();
        private final Object writing = new Object();
        private volatile boolean stopping;
        private boolean closed; // guarded by writing

        Pty(Native lib, int pid, int master, int wakeRead, int wakeWrite, Launch launch, ProcessId id,
            Consumer<? super ProcessEvent> emit) {
            this.lib = lib;
            this.pid = pid;
            this.master = master;
            this.wakeRead = wakeRead;
            this.wakeWrite = wakeWrite;
            this.launch = launch;
            this.id = id;
            this.emit = emit;
        }

        /** Emits Started, runs the reader and the waiter, and returns the exit once both are done. */
        Exit serve() {
            emit.accept(new ProcessEvent.Started(id, pid));
            Thread.ofPlatform().name("pty-wait-" + pid).daemon().start(this::waitLoop);
            Thread.ofPlatform().name("pty-read-" + pid).daemon().start(this::readLoop);
            int code;
            try {
                code = status.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                kill(Native.SIGKILL);
                code = awaitStatus();
            } catch (ExecutionException e) {
                code = -1;
            }
            try {
                drained.get(DRAIN_MS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                wake(); // a stray job holds the terminal open (Linux does not revoke it)
                awaitDrained();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                wake();
                awaitDrained();
            } catch (ExecutionException e) {
                // the reader failed; its output so far was sent
            }
            if (code < 0) {
                return new Exit.Killed(Native.SIGKILL); // lost track of it: it was killed, and is not ours to wait for
            }
            return Exit.ofWaitStatus(code);
        }

        private int awaitStatus() {
            try {
                return status.get(5, TimeUnit.SECONDS);
            } catch (InterruptedException | ExecutionException | TimeoutException e) {
                return -1;
            }
        }

        private void awaitDrained() {
            try {
                drained.get(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException e) {
                // give up on the reader; close releases the descriptor
            }
        }

        private void waitLoop() {
            try {
                status.complete(lib.waitpid(pid));
            } catch (Throwable t) {
                status.completeExceptionally(t);
            }
        }

        private void readLoop() {
            try (var arena = Arena.ofConfined()) {
                var buffer = arena.allocate(65536);
                while (true) {
                    long n = lib.readOrWake(master, wakeRead, buffer, arena);
                    if (n <= 0) {
                        break; // end of file (macOS), EIO once no slave is open (Linux), or woken
                    }
                    emit.accept(new ProcessEvent.Output(id, buffer.asSlice(0, n).toArray(ValueLayout.JAVA_BYTE)));
                }
                drained.complete(null);
            } catch (Throwable t) {
                drained.completeExceptionally(t);
            }
        }

        void write(byte[] bytes) throws IOException {
            synchronized (writing) {
                if (closed || status.isDone()) {
                    throw new IOException(id.value() + " has ended");
                }
                lib.writeAll(master, bytes);
            }
        }

        void resize(WindowSize size) {
            synchronized (writing) {
                if (!closed) {
                    lib.resize(master, size);
                }
            }
        }

        /** Hangs up the group and every descendant now, and kills the group if it outlives the grace. */
        void stop() {
            if (stopping || status.isDone()) {
                return;
            }
            stopping = true;
            var family = ProcessHandle.of(pid).map(h -> h.descendants().toList()).orElse(List.of());
            kill(Native.SIGHUP);
            for (var h : family) {
                lib.kill((int) h.pid(), Native.SIGHUP);
            }
            Thread.ofVirtual().start(() -> {
                try {
                    status.get(GRACE_MS, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    kill(Native.SIGKILL);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    // nothing to wait for
                }
                family.forEach(ProcessHandle::destroyForcibly);
            });
        }

        private void kill(int signal) {
            if (!status.isDone()) {
                lib.kill(-pid, signal); // the session's group: the child is its leader
                lib.kill(pid, signal);
            }
        }

        private void wake() {
            lib.writeAll(wakeWrite, new byte[] {1});
        }

        /** Frees the descriptors once the reader is done; never closes a descriptor a thread still reads. */
        void close() {
            synchronized (writing) {
                if (closed) {
                    return;
                }
                closed = true;
            }
            if (drained.isDone()) {
                lib.close(master);
            } // else the reader is stuck past every wake: leave its descriptor rather than hang in close
            lib.close(wakeRead);
            lib.close(wakeWrite);
        }
    }

    // ---- the C library ---------------------------------------------------------------------------------------

    /** The calls and constants this port needs, for the system it runs on; absent where it cannot run. */
    private static final class Native {

        static final int SIGHUP = 1;
        static final int SIGKILL = 9;

        private static Optional<Native> load() {
            if (!MAC && !LINUX) {
                return Optional.empty();
            }
            try {
                return Optional.of(new Native());
            } catch (Throwable t) { // a missing symbol, or no native access
                return Optional.empty();
            }
        }

        private final Linker linker = Linker.nativeLinker();
        private final SymbolLookup libc = linker.defaultLookup();
        private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT;
        private static final ValueLayout.OfShort SHORT = ValueLayout.JAVA_SHORT;
        private static final ValueLayout.OfLong LONG = ValueLayout.JAVA_LONG;
        private static final AddressLayout PTR = ValueLayout.ADDRESS;
        private static final StructLayout STATE = Linker.Option.captureStateLayout();
        private static final VarHandle ERRNO = STATE.varHandle(MemoryLayout.PathElement.groupElement("errno"));
        private static final Linker.Option ERR = Linker.Option.captureCallState("errno");

        private static final int O_RDWR = 2;
        private static final int O_NOCTTY = MAC ? 0x20000 : 0x100;
        private static final int O_CLOEXEC = MAC ? 0x1000000 : 0x80000;
        private static final long TIOCSWINSZ = MAC ? 0x80087467L : 0x5414L;
        private static final int F_SETFD = 2;
        private static final int FD_CLOEXEC = 1;
        private static final short POSIX_SPAWN_SETSIGDEF = 0x04;
        private static final short POSIX_SPAWN_SETSIGMASK = 0x08;
        private static final short POSIX_SPAWN_SETSID = MAC ? (short) 0x0400 : (short) 0x80;
        private static final short POSIX_SPAWN_CLOEXEC_DEFAULT = 0x4000; // macOS only
        private static final short POLLIN = 1;
        private static final int EINTR = 4;
        private static final int EAGAIN = MAC ? 35 : 11;

        /** Loaded after the constants above, which the constructor reads. */
        static final Optional<Native> LOADED = load();

        private final MethodHandle openpt;
        private final MethodHandle grantpt;
        private final MethodHandle unlockpt;
        private final MethodHandle ptsnameR;
        private final MethodHandle open;
        private final MethodHandle ioctl;
        private final MethodHandle fcntl;
        private final MethodHandle read;
        private final MethodHandle write;
        private final MethodHandle close;
        private final MethodHandle pipe;
        private final MethodHandle poll;
        private final MethodHandle waitpid;
        private final MethodHandle kill;
        private final MethodHandle sigemptyset;
        private final MethodHandle sigfillset;
        private final MethodHandle attrInit;
        private final MethodHandle attrDestroy;
        private final MethodHandle attrSetflags;
        private final MethodHandle attrSetsigmask;
        private final MethodHandle attrSetsigdefault;
        private final MethodHandle actionsInit;
        private final MethodHandle actionsDestroy;
        private final MethodHandle actionsOpen;
        private final MethodHandle actionsDup2;
        private final MethodHandle actionsChdir;
        private final MethodHandle actionsClosefrom; // null where glibc lacks it; macOS has CLOEXEC_DEFAULT
        private final MethodHandle spawnp;

        private Native() {
            openpt = function("posix_openpt", FunctionDescriptor.of(INT, INT), ERR);
            grantpt = function("grantpt", FunctionDescriptor.of(INT, INT), ERR);
            unlockpt = function("unlockpt", FunctionDescriptor.of(INT, INT), ERR);
            ptsnameR = function("ptsname_r", FunctionDescriptor.of(INT, INT, PTR, LONG));
            open = function("open", FunctionDescriptor.of(INT, PTR, INT), ERR, Linker.Option.firstVariadicArg(2));
            // variadic: on arm64 the variadic part goes on the stack, so the option is not optional
            ioctl = function("ioctl", FunctionDescriptor.of(INT, INT, LONG, PTR), ERR, Linker.Option.firstVariadicArg(2));
            fcntl = function("fcntl", FunctionDescriptor.of(INT, INT, INT, INT), ERR, Linker.Option.firstVariadicArg(2));
            read = function("read", FunctionDescriptor.of(LONG, INT, PTR, LONG), ERR);
            write = function("write", FunctionDescriptor.of(LONG, INT, PTR, LONG), ERR);
            close = function("close", FunctionDescriptor.of(INT, INT), ERR);
            pipe = function("pipe", FunctionDescriptor.of(INT, PTR), ERR);
            poll = function("poll", FunctionDescriptor.of(INT, PTR, INT, INT), ERR);
            waitpid = function("waitpid", FunctionDescriptor.of(INT, INT, PTR, INT), ERR);
            kill = function("kill", FunctionDescriptor.of(INT, INT, INT), ERR);
            sigemptyset = function("sigemptyset", FunctionDescriptor.of(INT, PTR));
            sigfillset = function("sigfillset", FunctionDescriptor.of(INT, PTR));
            attrInit = function("posix_spawnattr_init", FunctionDescriptor.of(INT, PTR));
            attrDestroy = function("posix_spawnattr_destroy", FunctionDescriptor.of(INT, PTR));
            attrSetflags = function("posix_spawnattr_setflags", FunctionDescriptor.of(INT, PTR, SHORT));
            attrSetsigmask = function("posix_spawnattr_setsigmask", FunctionDescriptor.of(INT, PTR, PTR));
            attrSetsigdefault = function("posix_spawnattr_setsigdefault", FunctionDescriptor.of(INT, PTR, PTR));
            actionsInit = function("posix_spawn_file_actions_init", FunctionDescriptor.of(INT, PTR));
            actionsDestroy = function("posix_spawn_file_actions_destroy", FunctionDescriptor.of(INT, PTR));
            actionsOpen = function("posix_spawn_file_actions_addopen", FunctionDescriptor.of(INT, PTR, INT, PTR, INT, INT));
            actionsDup2 = function("posix_spawn_file_actions_adddup2", FunctionDescriptor.of(INT, PTR, INT, INT));
            // macOS 26 renamed addchdir_np to addchdir; glibc has only the _np name
            actionsChdir = function(libc.find("posix_spawn_file_actions_addchdir").isPresent()
                    ? "posix_spawn_file_actions_addchdir" : "posix_spawn_file_actions_addchdir_np",
                    FunctionDescriptor.of(INT, PTR, PTR));
            actionsClosefrom = libc.find("posix_spawn_file_actions_addclosefrom_np")
                    .map(s -> linker.downcallHandle(s, FunctionDescriptor.of(INT, PTR, INT))).orElse(null);
            spawnp = function("posix_spawnp", FunctionDescriptor.of(INT, PTR, PTR, PTR, PTR, PTR, PTR));
        }

        private MethodHandle function(String name, FunctionDescriptor type, Linker.Option... options) {
            return linker.downcallHandle(libc.find(name).orElseThrow(() -> new UnsatisfiedLinkError(name)), type, options);
        }

        private static int errno(MemorySegment state) {
            return (int) ERRNO.get(state, 0L);
        }

        private static IllegalStateException failed(String call, MemorySegment state) {
            return new IllegalStateException(call + " failed, errno " + errno(state));
        }

        private static void check(String call, int result) {
            if (result != 0) {
                throw new IllegalStateException(call + " returned " + result);
            }
        }

        private static RuntimeException rethrow(Throwable t) {
            return t instanceof RuntimeException r ? r : new IllegalStateException(t);
        }

        /** Opens a terminal, spawns {@code command} on it and returns the process, not yet served. */
        Pty start(List<String> command, String directory, Map<String, String> environment, WindowSize size,
                  ProcessId id, Consumer<? super ProcessEvent> emit) {
            var launch = new Launch(command, java.nio.file.Path.of(directory), environment, new Io.Terminal(size));
            int master = -1;
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                master = (int) openpt.invokeExact(state, O_RDWR | O_NOCTTY | (MAC ? 0 : O_CLOEXEC));
                if (master < 0) {
                    throw failed("posix_openpt", state);
                }
                if (MAC && (int) fcntl.invokeExact(state, master, F_SETFD, FD_CLOEXEC) < 0) {
                    throw failed("fcntl", state);
                }
                if ((int) grantpt.invokeExact(state, master) != 0) {
                    throw failed("grantpt", state);
                }
                if ((int) unlockpt.invokeExact(state, master) != 0) {
                    throw failed("unlockpt", state);
                }
                var slaveName = arena.allocate(128);
                check("ptsname_r", (int) ptsnameR.invokeExact(master, slaveName, 128L));
                // macOS answers ENOTTY to TIOCSWINSZ on a master whose slave was never opened
                int slave = (int) open.invokeExact(state, slaveName, O_RDWR | O_NOCTTY | O_CLOEXEC);
                if (slave < 0) {
                    throw failed("open(" + slaveName.getString(0) + ")", state);
                }
                var attributes = arena.allocate(1024, 16);
                var actions = arena.allocate(1024, 16);
                var noSignals = arena.allocate(256, 16);
                var allSignals = arena.allocate(256, 16);
                check("sigemptyset", (int) sigemptyset.invokeExact(noSignals));
                check("sigfillset", (int) sigfillset.invokeExact(allSignals));
                check("posix_spawnattr_init", (int) attrInit.invokeExact(attributes));
                check("posix_spawn_file_actions_init", (int) actionsInit.invokeExact(actions));
                try {
                    resize(master, size);
                    short flags = (short) (POSIX_SPAWN_SETSID | POSIX_SPAWN_SETSIGMASK | POSIX_SPAWN_SETSIGDEF
                            | (MAC ? POSIX_SPAWN_CLOEXEC_DEFAULT : 0));
                    check("setflags", (int) attrSetflags.invokeExact(attributes, flags));
                    check("setsigmask", (int) attrSetsigmask.invokeExact(attributes, noSignals));
                    check("setsigdefault", (int) attrSetsigdefault.invokeExact(attributes, allSignals));
                    check("addopen", (int) actionsOpen.invokeExact(actions, 0, slaveName, O_RDWR, 0));
                    check("adddup2", (int) actionsDup2.invokeExact(actions, 0, 1));
                    check("adddup2", (int) actionsDup2.invokeExact(actions, 0, 2));
                    check("addchdir", (int) actionsChdir.invokeExact(actions, arena.allocateFrom(directory)));
                    if (actionsClosefrom != null) {
                        check("addclosefrom_np", (int) actionsClosefrom.invokeExact(actions, 3));
                    }
                    var variables = new ArrayList<String>();
                    environment.forEach((k, v) -> variables.add(k + "=" + v));
                    var pid = arena.allocate(INT);
                    var argv = MAC ? controlling(command, environment) : command;
                    int spawned = (int) spawnp.invokeExact(pid, arena.allocateFrom(argv.getFirst()),
                            actions, attributes, strings(arena, argv), strings(arena, variables));
                    if (spawned != 0) {
                        throw new IllegalStateException("Could not start " + command.getFirst() + " (errno "
                                + spawned + ")");
                    }
                    var fds = arena.allocate(INT, 2);
                    if ((int) pipe.invokeExact(state, fds) != 0) {
                        throw failed("pipe", state);
                    }
                    int wakeRead = fds.getAtIndex(INT, 0);
                    int wakeWrite = fds.getAtIndex(INT, 1);
                    if ((int) fcntl.invokeExact(state, wakeRead, F_SETFD, FD_CLOEXEC) < 0
                            || (int) fcntl.invokeExact(state, wakeWrite, F_SETFD, FD_CLOEXEC) < 0) {
                        throw failed("fcntl", state);
                    }
                    return new Pty(this, pid.get(INT, 0), master, wakeRead, wakeWrite, launch, id, emit);
                } finally {
                    int ignored = (int) close.invokeExact(state, slave);
                    ignored = (int) actionsDestroy.invokeExact(actions);
                    ignored = (int) attrDestroy.invokeExact(attributes);
                }
            } catch (Throwable t) {
                if (master >= 0) {
                    close(master);
                }
                throw rethrow(t);
            }
        }

        /** The shell that gives a program its controlling terminal on macOS before it runs. */
        static final java.nio.file.Path BASH = java.nio.file.Path.of("/bin/bash");

        /**
         * {@code command} as macOS must spawn it to have the terminal as its controlling terminal. A session leader
         * that {@code posix_spawn} starts there opens its terminal before it leaves the parent's session, so the
         * terminal never becomes its controlling one: no SIGWINCH reaches the program when the window is resized,
         * no SIGINT when Ctrl-C is typed, and {@code /dev/tty} cannot be opened. bash takes the terminal it was given
         * as its controlling one, so the command is run through {@code /bin/bash --posix -c 'exec "$0" "$@"'}, which
         * reads no startup file and replaces itself with the program (same process, same group). A command that
         * cannot be found on {@code PATH}, or a Mac without bash, is spawned as it is, so the spawn fails as before.
         */
        static List<String> controlling(List<String> command, Map<String, String> environment) {
            if (!java.nio.file.Files.isExecutable(BASH) || found(command.getFirst(), environment).isEmpty()) {
                return command;
            }
            var argv = new ArrayList<String>(List.of(BASH.toString(), "--posix", "-c", "exec \"$0\" \"$@\""));
            argv.addAll(command);
            return argv;
        }

        /** {@code program} as {@code posix_spawnp} would find it: a path as it is, else on {@code PATH}. */
        private static java.util.Optional<java.nio.file.Path> found(String program, Map<String, String> environment) {
            if (program.contains("/")) {
                var path = java.nio.file.Path.of(program);
                return java.nio.file.Files.isExecutable(path) ? java.util.Optional.of(path) : java.util.Optional.empty();
            }
            var path = environment.getOrDefault("PATH", "/usr/bin:/bin:/usr/sbin:/sbin");
            for (var dir : path.split(":")) {
                var candidate = java.nio.file.Path.of(dir.isEmpty() ? "." : dir, program);
                if (java.nio.file.Files.isExecutable(candidate) && !java.nio.file.Files.isDirectory(candidate)) {
                    return java.util.Optional.of(candidate);
                }
            }
            return java.util.Optional.empty();
        }

        private static MemorySegment strings(Arena arena, List<String> list) {
            var array = arena.allocate(PTR, list.size() + 1L);
            for (int i = 0; i < list.size(); i++) {
                array.setAtIndex(PTR, i, arena.allocateFrom(list.get(i)));
            }
            array.setAtIndex(PTR, list.size(), MemorySegment.NULL);
            return array;
        }

        void resize(int master, WindowSize size) {
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                var winsize = arena.allocate(8);
                winsize.set(SHORT, 0, (short) size.rows());
                winsize.set(SHORT, 2, (short) size.columns());
                int ignored = (int) ioctl.invokeExact(state, master, TIOCSWINSZ, winsize);
            } catch (Throwable t) {
                throw rethrow(t);
            }
        }

        void writeAll(int fd, byte[] bytes) {
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                var segment = arena.allocateFrom(ValueLayout.JAVA_BYTE, bytes);
                long done = 0;
                while (done < bytes.length) {
                    long n = (long) write.invokeExact(state, fd, segment.asSlice(done), bytes.length - done);
                    if (n < 0 && (errno(state) == EINTR || errno(state) == EAGAIN)) {
                        continue;
                    }
                    if (n < 0) {
                        throw failed("write", state);
                    }
                    done += n;
                }
            } catch (Throwable t) {
                throw rethrow(t);
            }
        }

        /** Blocks until {@code master} has bytes, ends, or {@code wake} is written; returns what was read, or 0. */
        long readOrWake(int master, int wake, MemorySegment buffer, Arena arena) throws Throwable {
            var state = arena.allocate(STATE);
            var fds = arena.allocate(16);
            while (true) {
                fds.set(INT, 0, master);
                fds.set(SHORT, 4, POLLIN);
                fds.set(SHORT, 6, (short) 0);
                fds.set(INT, 8, wake);
                fds.set(SHORT, 12, POLLIN);
                fds.set(SHORT, 14, (short) 0);
                int r = (int) poll.invokeExact(state, fds, 2, -1);
                if (r < 0 && errno(state) == EINTR) {
                    continue;
                }
                if (r < 0) {
                    throw failed("poll", state);
                }
                if (fds.get(SHORT, 14) != 0) {
                    return 0;
                }
                if (fds.get(SHORT, 6) == 0) {
                    continue;
                }
                long n = (long) read.invokeExact(state, master, buffer, buffer.byteSize());
                if (n < 0 && (errno(state) == EINTR || errno(state) == EAGAIN)) {
                    continue;
                }
                return Math.max(n, 0);
            }
        }

        int waitpid(int pid) throws Throwable {
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                var status = arena.allocate(INT);
                while (true) {
                    int r = (int) waitpid.invokeExact(state, pid, status, 0);
                    if (r == pid) {
                        return status.get(INT, 0);
                    }
                    if (r < 0 && errno(state) != EINTR) {
                        throw failed("waitpid", state);
                    }
                }
            }
        }

        void kill(int pid, int signal) {
            try (var arena = Arena.ofConfined()) {
                int ignored = (int) kill.invokeExact(arena.allocate(STATE), pid, signal);
            } catch (Throwable t) {
                throw rethrow(t);
            }
        }

        void close(int fd) {
            try (var arena = Arena.ofConfined()) {
                int ignored = (int) close.invokeExact(arena.allocate(STATE), fd);
            } catch (Throwable t) {
                throw rethrow(t);
            }
        }
    }
}
