package lotus.process.spike;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import lotus.process.Exit;

/**
 * SPIKE for task 4.6, throwaway: a shell on a pseudo-terminal through the Foreign Function and Memory API
 * alone, on macOS and Linux. It proves the facts in {@code docs/research/pty.md} and is not the
 * implementation of {@code ProcessPort}.
 *
 * <p>The recipe: {@code posix_openpt}, then the parent opens the slave once so macOS accepts
 * {@code TIOCSWINSZ}; {@code posix_spawnp} with {@code POSIX_SPAWN_SETSID}, an empty signal mask and default
 * dispositions, and file actions that open the slave by path as fds 0, 1 and 2, so the new session leader
 * gets it as its controlling terminal; no {@code fork} in the JVM. One platform thread reads the master
 * with {@code poll} on the master and a wake pipe, one waits in {@code waitpid}: blocking native calls pin a
 * virtual thread's carrier.
 *
 * <p>Run it with {@code --enable-native-access=ALL-UNNAMED}; {@link #main} prints the report quoted in the
 * decision document.
 */
@SuppressWarnings("restricted")
public final class PtySpike {

    private PtySpike() {
    }

    static final boolean MAC = System.getProperty("os.name").startsWith("Mac");

    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup LIBC = LINKER.defaultLookup();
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
    private static final int SIGHUP = 1;
    private static final int SIGKILL = 9;

    private static MethodHandle function(String name, FunctionDescriptor type, Linker.Option... options) {
        return LINKER.downcallHandle(LIBC.find(name).orElseThrow(() -> new UnsatisfiedLinkError(name)), type, options);
    }

    private static final MethodHandle OPENPT = function("posix_openpt", FunctionDescriptor.of(INT, INT), ERR);
    private static final MethodHandle GRANTPT = function("grantpt", FunctionDescriptor.of(INT, INT), ERR);
    private static final MethodHandle UNLOCKPT = function("unlockpt", FunctionDescriptor.of(INT, INT), ERR);
    private static final MethodHandle PTSNAME_R = function("ptsname_r", FunctionDescriptor.of(INT, INT, PTR, LONG));
    private static final MethodHandle OPEN = function("open", FunctionDescriptor.of(INT, PTR, INT), ERR,
            Linker.Option.firstVariadicArg(2));
    // ioctl and fcntl are variadic: on arm64 the variadic part goes on the stack, so the option is not optional
    private static final MethodHandle IOCTL = function("ioctl", FunctionDescriptor.of(INT, INT, LONG, PTR), ERR,
            Linker.Option.firstVariadicArg(2));
    private static final MethodHandle FCNTL = function("fcntl", FunctionDescriptor.of(INT, INT, INT, INT), ERR,
            Linker.Option.firstVariadicArg(2));
    private static final MethodHandle READ = function("read", FunctionDescriptor.of(LONG, INT, PTR, LONG), ERR);
    private static final MethodHandle WRITE = function("write", FunctionDescriptor.of(LONG, INT, PTR, LONG), ERR);
    private static final MethodHandle CLOSE = function("close", FunctionDescriptor.of(INT, INT), ERR);
    private static final MethodHandle PIPE = function("pipe", FunctionDescriptor.of(INT, PTR), ERR);
    private static final MethodHandle POLL = function("poll", FunctionDescriptor.of(INT, PTR, INT, INT), ERR);
    private static final MethodHandle WAITPID = function("waitpid", FunctionDescriptor.of(INT, INT, PTR, INT), ERR);
    private static final MethodHandle KILL = function("kill", FunctionDescriptor.of(INT, INT, INT), ERR);
    private static final MethodHandle SIGEMPTYSET = function("sigemptyset", FunctionDescriptor.of(INT, PTR));
    private static final MethodHandle SIGFILLSET = function("sigfillset", FunctionDescriptor.of(INT, PTR));
    private static final MethodHandle ATTR_INIT = function("posix_spawnattr_init", FunctionDescriptor.of(INT, PTR));
    private static final MethodHandle ATTR_DESTROY = function("posix_spawnattr_destroy", FunctionDescriptor.of(INT, PTR));
    private static final MethodHandle ATTR_SETFLAGS = function("posix_spawnattr_setflags",
            FunctionDescriptor.of(INT, PTR, SHORT));
    private static final MethodHandle ATTR_SETSIGMASK = function("posix_spawnattr_setsigmask",
            FunctionDescriptor.of(INT, PTR, PTR));
    private static final MethodHandle ATTR_SETSIGDEFAULT = function("posix_spawnattr_setsigdefault",
            FunctionDescriptor.of(INT, PTR, PTR));
    private static final MethodHandle ACTIONS_INIT = function("posix_spawn_file_actions_init",
            FunctionDescriptor.of(INT, PTR));
    private static final MethodHandle ACTIONS_DESTROY = function("posix_spawn_file_actions_destroy",
            FunctionDescriptor.of(INT, PTR));
    private static final MethodHandle ACTIONS_OPEN = function("posix_spawn_file_actions_addopen",
            FunctionDescriptor.of(INT, PTR, INT, PTR, INT, INT));
    private static final MethodHandle ACTIONS_DUP2 = function("posix_spawn_file_actions_adddup2",
            FunctionDescriptor.of(INT, PTR, INT, INT));
    // macOS 26 renamed addchdir_np to addchdir; glibc 2.29 has only the _np name
    private static final MethodHandle ACTIONS_CHDIR = function(
            LIBC.find("posix_spawn_file_actions_addchdir").isPresent()
                    ? "posix_spawn_file_actions_addchdir" : "posix_spawn_file_actions_addchdir_np",
            FunctionDescriptor.of(INT, PTR, PTR));
    // glibc 2.34+; macOS gets the same from POSIX_SPAWN_CLOEXEC_DEFAULT
    private static final MethodHandle ACTIONS_CLOSEFROM = LIBC.find("posix_spawn_file_actions_addclosefrom_np")
            .map(s -> LINKER.downcallHandle(s, FunctionDescriptor.of(INT, PTR, INT))).orElse(null);
    private static final MethodHandle SPAWNP = function("posix_spawnp",
            FunctionDescriptor.of(INT, PTR, PTR, PTR, PTR, PTR, PTR));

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

    /** A process on a pty: the master, the pid, the wake pipe, and the two threads that serve them. */
    static final class Pty implements AutoCloseable {
        final int pid;
        private final int master;
        private final int wakeRead;
        private final int wakeWrite;
        final CompletableFuture<Integer> waitStatus = new CompletableFuture<>();
        final CompletableFuture<Void> drained = new CompletableFuture<>();
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private boolean closed;

        private Pty(int pid, int master, int wakeRead, int wakeWrite) {
            this.pid = pid;
            this.master = master;
            this.wakeRead = wakeRead;
            this.wakeWrite = wakeWrite;
        }

        static Pty start(List<String> command, Path directory, Map<String, String> environment, int columns,
                         int rows) {
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                int master = (int) OPENPT.invokeExact(state, O_RDWR | O_NOCTTY | (MAC ? 0 : O_CLOEXEC));
                if (master < 0) {
                    throw failed("posix_openpt", state);
                }
                if (MAC && (int) FCNTL.invokeExact(state, master, F_SETFD, FD_CLOEXEC) < 0) {
                    throw failed("fcntl", state);
                }
                if ((int) GRANTPT.invokeExact(state, master) != 0) {
                    throw failed("grantpt", state);
                }
                if ((int) UNLOCKPT.invokeExact(state, master) != 0) {
                    throw failed("unlockpt", state);
                }
                var slaveName = arena.allocate(128);
                check("ptsname_r", (int) PTSNAME_R.invokeExact(master, slaveName, 128L));
                // macOS answers ENOTTY to TIOCSWINSZ on a master whose slave was never opened
                int slave = (int) OPEN.invokeExact(state, slaveName, O_RDWR | O_NOCTTY | O_CLOEXEC);
                if (slave < 0) {
                    throw failed("open(" + slaveName.getString(0) + ")", state);
                }
                var attributes = arena.allocate(1024, 16);
                var actions = arena.allocate(1024, 16);
                var noSignals = arena.allocate(256, 16);
                var allSignals = arena.allocate(256, 16);
                check("sigemptyset", (int) SIGEMPTYSET.invokeExact(noSignals));
                check("sigfillset", (int) SIGFILLSET.invokeExact(allSignals));
                check("posix_spawnattr_init", (int) ATTR_INIT.invokeExact(attributes));
                check("posix_spawn_file_actions_init", (int) ACTIONS_INIT.invokeExact(actions));
                try {
                    resize(master, columns, rows);
                    short flags = (short) (POSIX_SPAWN_SETSID | POSIX_SPAWN_SETSIGMASK | POSIX_SPAWN_SETSIGDEF
                            | (MAC ? POSIX_SPAWN_CLOEXEC_DEFAULT : 0));
                    check("setflags", (int) ATTR_SETFLAGS.invokeExact(attributes, flags));
                    check("setsigmask", (int) ATTR_SETSIGMASK.invokeExact(attributes, noSignals));
                    check("setsigdefault", (int) ATTR_SETSIGDEFAULT.invokeExact(attributes, allSignals));
                    check("addopen", (int) ACTIONS_OPEN.invokeExact(actions, 0, slaveName, O_RDWR, 0));
                    check("adddup2", (int) ACTIONS_DUP2.invokeExact(actions, 0, 1));
                    check("adddup2", (int) ACTIONS_DUP2.invokeExact(actions, 0, 2));
                    check("addchdir", (int) ACTIONS_CHDIR.invokeExact(actions, arena.allocateFrom(directory.toString())));
                    if (ACTIONS_CLOSEFROM != null) {
                        check("addclosefrom_np", (int) ACTIONS_CLOSEFROM.invokeExact(actions, 3));
                    }
                    var variables = new ArrayList<String>();
                    environment.forEach((k, v) -> variables.add(k + "=" + v));
                    var pid = arena.allocate(INT);
                    check("posix_spawnp", (int) SPAWNP.invokeExact(pid, arena.allocateFrom(command.getFirst()),
                            actions, attributes, strings(arena, command), strings(arena, variables)));
                    var pipe = arena.allocate(INT, 2);
                    if ((int) PIPE.invokeExact(state, pipe) != 0) {
                        throw failed("pipe", state);
                    }
                    int wakeRead = pipe.getAtIndex(INT, 0);
                    int wakeWrite = pipe.getAtIndex(INT, 1);
                    if ((int) FCNTL.invokeExact(state, wakeRead, F_SETFD, FD_CLOEXEC) < 0
                            || (int) FCNTL.invokeExact(state, wakeWrite, F_SETFD, FD_CLOEXEC) < 0) {
                        throw failed("fcntl", state);
                    }
                    var pty = new Pty(pid.get(INT, 0), master, wakeRead, wakeWrite);
                    Thread.ofPlatform().name("pty-wait-" + pty.pid).daemon().start(pty::waitLoop);
                    Thread.ofPlatform().name("pty-read-" + pty.pid).daemon().start(pty::readLoop);
                    return pty;
                } finally {
                    check("close(slave)", (int) CLOSE.invokeExact(state, slave));
                    check("posix_spawn_file_actions_destroy", (int) ACTIONS_DESTROY.invokeExact(actions));
                    check("posix_spawnattr_destroy", (int) ATTR_DESTROY.invokeExact(attributes));
                }
            } catch (Throwable t) {
                throw rethrow(t);
            }
        }

        private static MemorySegment strings(Arena arena, List<String> list) {
            var array = arena.allocate(PTR, list.size() + 1L);
            for (int i = 0; i < list.size(); i++) {
                array.setAtIndex(PTR, i, arena.allocateFrom(list.get(i)));
            }
            array.setAtIndex(PTR, list.size(), MemorySegment.NULL);
            return array;
        }

        private static void resize(int master, int columns, int rows) throws Throwable {
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                var size = arena.allocate(8);
                size.set(SHORT, 0, (short) rows);
                size.set(SHORT, 2, (short) columns);
                if ((int) IOCTL.invokeExact(state, master, TIOCSWINSZ, size) != 0) {
                    throw failed("ioctl(TIOCSWINSZ)", state);
                }
            }
        }

        void resize(int columns, int rows) {
            try {
                resize(master, columns, rows);
            } catch (Throwable t) {
                throw rethrow(t);
            }
        }

        void write(String text) {
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                var bytes = text.getBytes(StandardCharsets.UTF_8);
                var segment = arena.allocateFrom(ValueLayout.JAVA_BYTE, bytes);
                long done = 0;
                while (done < bytes.length) {
                    long n = (long) WRITE.invokeExact(state, master, segment.asSlice(done), bytes.length - done);
                    if (n < 0 && errno(state) == EINTR) {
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

        private void waitLoop() {
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                var status = arena.allocate(INT);
                while (true) {
                    int r = (int) WAITPID.invokeExact(state, pid, status, 0);
                    if (r == pid) {
                        waitStatus.complete(status.get(INT, 0));
                        return;
                    }
                    if (r < 0 && errno(state) != EINTR) {
                        throw failed("waitpid", state);
                    }
                }
            } catch (Throwable t) {
                waitStatus.completeExceptionally(t);
            }
        }

        private void readLoop() {
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                var fds = arena.allocate(16);
                var buffer = arena.allocate(65536);
                while (true) {
                    fds.set(INT, 0, master);
                    fds.set(SHORT, 4, POLLIN);
                    fds.set(SHORT, 6, (short) 0);
                    fds.set(INT, 8, wakeRead);
                    fds.set(SHORT, 12, POLLIN);
                    fds.set(SHORT, 14, (short) 0);
                    int r = (int) POLL.invokeExact(state, fds, 2, -1);
                    if (r < 0 && errno(state) == EINTR) {
                        continue;
                    }
                    if (r < 0) {
                        throw failed("poll", state);
                    }
                    if (fds.get(SHORT, 14) != 0) {
                        break;
                    }
                    if (fds.get(SHORT, 6) == 0) {
                        continue;
                    }
                    long n = (long) READ.invokeExact(state, master, buffer, buffer.byteSize());
                    if (n > 0) {
                        synchronized (out) {
                            out.write(buffer.asSlice(0, n).toArray(ValueLayout.JAVA_BYTE));
                        }
                        continue;
                    }
                    if (n < 0 && (errno(state) == EINTR || errno(state) == EAGAIN)) {
                        continue;
                    }
                    break; // 0: end of file (macOS); EIO: no slave open any more (Linux)
                }
                drained.complete(null);
            } catch (Throwable t) {
                drained.completeExceptionally(t);
            }
        }

        String output() {
            synchronized (out) {
                return out.toString(StandardCharsets.UTF_8);
            }
        }

        boolean awaitOutput(String needle, long millis) throws InterruptedException {
            long end = System.nanoTime() + millis * 1_000_000;
            while (System.nanoTime() < end) {
                if (output().contains(needle)) {
                    return true;
                }
                Thread.sleep(5);
            }
            return false;
        }

        Exit exit(long seconds) throws Exception {
            return Exit.ofWaitStatus(waitStatus.get(seconds, TimeUnit.SECONDS));
        }

        /** Hangs up the session's group and every descendant, then kills the group if it outlives the grace. */
        void stop(long graceMillis) {
            var family = ProcessHandle.of(pid).map(h -> h.descendants().toList()).orElse(List.of());
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                int ignored = (int) KILL.invokeExact(state, -pid, SIGHUP);
                for (var h : family) {
                    ignored = (int) KILL.invokeExact(state, (int) h.pid(), SIGHUP);
                }
                try {
                    waitStatus.get(graceMillis, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    ignored = (int) KILL.invokeExact(state, -pid, SIGKILL);
                }
                for (var h : family) {
                    h.destroyForcibly();
                }
            } catch (Throwable t) {
                throw rethrow(t);
            }
        }

        /** Stops the process if needed, wakes the reader if a stray holder keeps the slave open, frees the fds. */
        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (!waitStatus.isDone()) {
                stop(500);
            }
            try (var arena = Arena.ofConfined()) {
                var state = arena.allocate(STATE);
                waitStatus.get(5, TimeUnit.SECONDS);
                try {
                    drained.get(300, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    long n = (long) WRITE.invokeExact(state, wakeWrite, arena.allocate(1), 1L);
                    if (n != 1) {
                        throw failed("write(wake pipe)", state);
                    }
                    drained.get(5, TimeUnit.SECONDS);
                }
                check("close(master)", (int) CLOSE.invokeExact(state, master));
                check("close(wake)", (int) CLOSE.invokeExact(state, wakeRead));
                check("close(wake)", (int) CLOSE.invokeExact(state, wakeWrite));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while closing pty " + pid, e);
            } catch (Throwable t) {
                throw rethrow(t);
            }
        }
    }

    /** What a run of the spike saw. */
    record Report(String transcript, String tty, String sizeBefore, String sizeAfter, boolean winch,
                  boolean interrupted, Exit exit, Exit stopped, boolean jobSurvivedStop, Exit holderShell,
                  boolean holderKeptSlaveOpen, double closeWithHolderMillis, int shortSessions,
                  long fdsBefore, long fdsAfter, int threadsBefore, int threadsAfter, long childrenAfter) {
    }

    static final List<String> BASH = List.of("/bin/bash", "--noprofile", "--norc", "-i");

    static Map<String, String> environment() {
        return Map.of("TERM", "xterm-256color", "PATH", "/usr/bin:/bin:/usr/sbin:/sbin",
                "HOME", System.getProperty("user.home"), "LANG", "en_US.UTF-8");
    }

    static long openFds() throws Exception {
        try (var fds = Files.list(Path.of("/dev/fd"))) {
            return fds.count();
        }
    }

    private static String value(String output, String regex) {
        var m = Pattern.compile(regex).matcher(output);
        return m.find() ? m.group(1) : "";
    }

    private static void await(Pty pty, String needle) throws InterruptedException {
        if (!pty.awaitOutput(needle, 5000)) {
            throw new AssertionError("no '" + needle + "' in:\n" + pty.output());
        }
    }

    /** Runs every check, logging timings to {@code log}; throws {@link AssertionError} when a step stalls. */
    static Report run(int shortSessions, PrintStream log) throws Exception {
        log.println("os: " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
                + System.getProperty("os.arch") + ", java " + Runtime.version());
        long fdsBefore = openFds();
        int threadsBefore = Thread.getAllStackTraces().size();
        var tmp = Path.of(System.getProperty("java.io.tmpdir"));

        String transcript;
        String tty;
        String sizeBefore;
        String sizeAfter;
        boolean winch;
        boolean interrupted;
        Exit exit;
        long t0 = System.nanoTime();
        try (var pty = Pty.start(BASH, tmp, environment(), 80, 24)) {
            long spawned = System.nanoTime();
            pty.write("PS1='$ '; trap 'echo WINCH-\"SEEN\"' WINCH; echo READ\"Y\"\n");
            await(pty, "READY\r\n");
            log.printf("posix_spawn: %.1f ms, first command echoed: %.1f ms%n", (spawned - t0) / 1e6,
                    (System.nanoTime() - t0) / 1e6);
            pty.write("printf 'TTY=%s SIZE=%s\\n' \"$(tty)\" \"$(stty size)\"; echo DONE$((1))\n");
            await(pty, "DONE1\r\n");
            Thread.sleep(100);
            long r0 = System.nanoTime();
            pty.resize(132, 40);
            winch = pty.awaitOutput("WINCH-SEEN", 3000);
            log.printf("resize -> SIGWINCH trap ran: %.1f ms%n", (System.nanoTime() - r0) / 1e6);
            pty.write("printf 'SIZE2=%s\\n' \"$(stty size)\"; echo DONE$((2))\n");
            await(pty, "DONE2\r\n");
            pty.write("sleep 30\n");
            Thread.sleep(300);
            long c0 = System.nanoTime();
            pty.write("\u0003");
            pty.write("echo SLEEP-STATUS=$?\n");
            interrupted = pty.awaitOutput("SLEEP-STATUS=130", 3000);
            log.printf("^C interrupted the foreground sleep: %.1f ms%n", (System.nanoTime() - c0) / 1e6);
            pty.write("printf 'caf\\xc3\\xa9 \\xe2\\x9c\\x93\\n'; exit 7\n");
            exit = pty.exit(5);
            pty.drained.get(5, TimeUnit.SECONDS);
            transcript = pty.output();
            tty = value(transcript, "TTY=(/\\S+)");
            sizeBefore = value(transcript, "SIZE=(\\d+ \\d+)");
            sizeAfter = value(transcript, "SIZE2=(\\d+ \\d+)");
        }

        Exit stopped;
        boolean jobSurvived;
        try (var pty = Pty.start(BASH, Path.of("/"), environment(), 80, 24)) {
            pty.write("PS1='$ '; sleep 1000 & echo B\"G\"=$!\n");
            await(pty, "BG=");
            Thread.sleep(200);
            var m = Pattern.compile("BG=(\\d+)").matcher(pty.output());
            if (!m.find()) {
                throw new AssertionError(pty.output());
            }
            long job = Long.parseLong(m.group(1));
            pty.write("sleep 2000\n");
            Thread.sleep(200);
            var family = ProcessHandle.of(pty.pid).orElseThrow().descendants()
                    .map(h -> h.pid() + ":" + h.info().command().orElse("?")).toList();
            long s0 = System.nanoTime();
            pty.stop(500);
            stopped = pty.exit(5);
            double took = (System.nanoTime() - s0) / 1e6;
            jobSurvived = outlives(job, 2_000);
            log.printf("stop: shell %s in %.1f ms; descendants were %s; background job %d still running 2 s later: %s%n",
                    stopped, took, family, job, jobSurvived);
        }

        Exit holderShell;
        boolean holderKeptSlaveOpen;
        double closeMillis;
        var pty3 = Pty.start(BASH, Path.of("/"), environment(), 80, 24);
        try {
            var pty = pty3;
            pty.write("set +H\nPS1='$ '; (trap '' HUP; exec sleep 1000) > /dev/tty 2>&1 & disown; echo HOLD=$!; exit 0\n");
            holderShell = pty.exit(5);
            var m = Pattern.compile("HOLD=(\\d+)").matcher(pty.output());
            long holder = m.find() ? Long.parseLong(m.group(1)) : -1;
            Thread.sleep(100);
            holderKeptSlaveOpen = !pty.drained.isDone();
            boolean holderAlive = ProcessHandle.of(holder).map(ProcessHandle::isAlive).orElse(false);
            long c0 = System.nanoTime();
            pty.close();
            closeMillis = (System.nanoTime() - c0) / 1e6;
            log.printf("shell %s; disowned job %d alive: %s; reader still blocked after the shell exited: %s;"
                    + " close() returned in %.1f ms%n", holderShell, holder, holderAlive, holderKeptSlaveOpen, closeMillis);
            ProcessHandle.of(holder).ifPresent(ProcessHandle::destroyForcibly);
        } finally {
            pty3.close();
        }

        long l0 = System.nanoTime();
        for (int i = 0; i < shortSessions; i++) {
            try (var pty = Pty.start(List.of("/bin/sh", "-c", "echo hi; exit 3"), Path.of("/"), environment(), 80, 24)) {
                var e = pty.exit(5);
                pty.drained.get(5, TimeUnit.SECONDS);
                if (!e.equals(new Exit.Exited(3)) || !pty.output().contains("hi")) {
                    throw new AssertionError(e + " " + pty.output());
                }
            }
        }
        log.printf("%d short sessions (sh -c 'echo hi; exit 3'): %.2f ms each%n", shortSessions,
                (System.nanoTime() - l0) / 1e6 / shortSessions);
        Thread.sleep(200);
        long fdsAfter = openFds();
        int threadsAfter = Thread.getAllStackTraces().size();
        long children = ProcessHandle.current().children().count();
        log.println("open fds: " + fdsBefore + " before, " + fdsAfter + " after; threads: " + threadsBefore
                + " before, " + threadsAfter + " after; live children after: " + children);
        return new Report(transcript, tty, sizeBefore, sizeAfter, winch, interrupted, exit, stopped, jobSurvived,
                holderShell, holderKeptSlaveOpen, closeMillis, shortSessions, fdsBefore, fdsAfter, threadsBefore,
                threadsAfter, children);
    }

    /**
     * Whether process {@code pid} still runs after {@code millis}: a killed process whose parent is gone waits as a
     * zombie until the system's init reaps it, which some containers do late, so a zombie counts as ended.
     */
    static boolean outlives(long pid, long millis) throws InterruptedException {
        long end = System.nanoTime() + millis * 1_000_000;
        while (running(pid)) {
            if (System.nanoTime() > end) {
                return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    private static boolean running(long pid) {
        if (ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) {
            try {
                var stat = Files.readString(Path.of("/proc", Long.toString(pid), "stat"));
                return stat.charAt(stat.lastIndexOf(')') + 2) != 'Z';
            } catch (java.io.IOException | RuntimeException e) {
                return true;
            }
        }
        return false;
    }

    /** Prints the report: {@code java --enable-native-access=ALL-UNNAMED ... lotus.process.spike.PtySpike}. */
    public static void main(String[] args) throws Exception {
        var report = run(args.length > 0 ? Integer.parseInt(args[0]) : 100, System.out);
        System.out.println("tty " + report.tty() + ", size " + report.sizeBefore() + " then " + report.sizeAfter()
                + ", SIGWINCH " + report.winch() + ", ^C " + report.interrupted() + ", exit " + report.exit());
        System.out.println("---- transcript ----");
        System.out.println(report.transcript().replace("\r", "\\r").replace("\u001b", "\\e"));
    }
}
