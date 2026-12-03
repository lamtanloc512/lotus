package lotus.pad;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import lotus.core.vt.TermCells;
import lotus.core.vt.Terminal;
import lotus.kit.Theme;
import lotus.process.Launch;
import lotus.process.ProcessEvent;
import lotus.process.ProcessId;
import lotus.process.Processes;
import lotus.process.WindowSize;

/**
 * The terminal under a flood of output on a real pseudo-terminal, with a simulated UI thread that runs a frame every
 * 16.7 ms as the window host does: it applies every queued message, then views the shown screen once. Not a test.
 *
 * <p>Run from the repository's root (programs run in a temporary HOME):
 * <pre>
 * mvn -q test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt -Dmdep.includeScope=test -pl lotus-pad -am
 * java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/test-classes:lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.TermBench
 * </pre>
 */
final class TermBench {

    private static final double FRAME = 1.0 / 60;
    private static final Path HOME = Path.of("/tmp/terminal-home");
    private static final TermCells.Palette PALETTE = Terminals.palette(Theme.dark());

    private TermBench() {
    }

    /** What one run measured. */
    record Numbers(String name, long bytes, double seconds, long messages, List<Double> frameMs, long maxBacklog,
                   double stopMs, double echoMs) {
        void print() {
            var sorted = frameMs.stream().sorted().toList();
            double p50 = sorted.isEmpty() ? 0 : sorted.get(sorted.size() / 2);
            double p95 = sorted.isEmpty() ? 0 : sorted.get((int) (sorted.size() * 0.95));
            double max = sorted.isEmpty() ? 0 : sorted.getLast();
            System.out.printf(Locale.ROOT, "%-28s %7.1f MB in %6.2f s = %6.1f MB/s | %6d msgs (%5.0f/s, %6.1f KB each) |"
                            + " UI ms/frame p50 %5.2f p95 %6.2f max %7.2f | backlog max %7.1f MB | stop %s | echo %s%n",
                    name, bytes / 1e6, seconds, bytes / 1e6 / seconds, messages, messages / seconds,
                    messages == 0 ? 0 : bytes / 1024.0 / messages, p50, p95, max, maxBacklog / 1e6,
                    stopMs < 0 ? "-" : String.format(Locale.ROOT, "%.0f ms", stopMs),
                    echoMs < 0 ? "-" : String.format(Locale.ROOT, "%.0f ms", echoMs));
        }
    }

    /** One way of getting a pty's output onto the UI thread. */
    interface Pipeline {
        /** Called on the pty's reader thread for each read. */
        void output(byte[] bytes);

        /** Called once per frame on the UI thread: everything that waits; returns whether the screen changed. */
        boolean frame();

        /** Bytes read but not yet on the UI thread's screen. */
        long backlog();

        /** The screen the UI shows. */
        Terminal shown();

        /** Whether the bytes shown so far hold {@code b}. */
        boolean seen(byte b);
    }

    /** Before: every read is a message, parsed on the UI thread when its frame applies it. */
    static final class OnTheUiThread implements Pipeline {
        private final ConcurrentLinkedQueue<byte[]> queue = new ConcurrentLinkedQueue<>();
        private final AtomicLong waiting = new AtomicLong();
        private Terminal term;
        private volatile boolean seenMark;
        private final byte mark;
        long messages;

        OnTheUiThread(int cols, int rows, byte mark) {
            term = Terminal.of(cols, rows);
            this.mark = mark;
        }

        @Override
        public void output(byte[] bytes) {
            waiting.addAndGet(bytes.length);
            queue.add(bytes);
        }

        @Override
        public boolean frame() {
            int n = queue.size();
            for (int i = 0; i < n; i++) {
                var bytes = queue.poll();
                term = term.feed(bytes);
                messages++;
                waiting.addAndGet(-bytes.length);
                if (!seenMark) {
                    for (byte b : bytes) {
                        if (b == mark) {
                            seenMark = true;
                            break;
                        }
                    }
                }
            }
            return n > 0;
        }

        @Override
        public long backlog() {
            return waiting.get();
        }

        @Override
        public Terminal shown() {
            return term;
        }

        @Override
        public boolean seen(byte b) {
            return seenMark;
        }
    }

    /** After: the reader parses ({@link lotus.core.vt.TermFeed}); the UI takes the newest frame, one per 8 ms at most. */
    static final class OffTheUiThread implements Pipeline {
        private record Taken(Terminal term, long upTo) {
        }

        private final ConcurrentLinkedQueue<Taken> queue = new ConcurrentLinkedQueue<>();
        final lotus.core.vt.TermFeed feed;
        private final byte mark;
        private volatile long markAt = -1;
        private final AtomicLong read = new AtomicLong();
        private volatile long shownBytes;
        private Terminal term;
        long messages;

        OffTheUiThread(int cols, int rows, byte mark) {
            this.mark = mark;
            term = Terminal.of(cols, rows);
            feed = lotus.core.vt.TermFeed.of(term, Consoles.FRAME, f -> queue.add(new Taken(f.terminal(), read.get())));
        }

        @Override
        public void output(byte[] bytes) {
            long before = read.getAndAdd(bytes.length);
            if (markAt < 0) {
                for (int i = 0; i < bytes.length; i++) {
                    if (bytes[i] == mark) {
                        markAt = before + i;
                        break;
                    }
                }
            }
            feed.accept(bytes, 0, bytes.length);
        }

        @Override
        public boolean frame() {
            int n = queue.size();
            for (int i = 0; i < n; i++) {
                var taken = queue.poll();
                term = taken.term();
                shownBytes = taken.upTo();
                messages++;
            }
            return n > 0;
        }

        @Override
        public long backlog() {
            return read.get() - shownBytes;
        }

        @Override
        public Terminal shown() {
            return term;
        }

        @Override
        public boolean seen(byte b) {
            return markAt >= 0 && shownBytes > markAt;
        }
    }

    /**
     * Runs {@code script} on a pty and draws frames until it ended and everything is shown; after {@code interruptAt}
     * seconds (if positive) types {@code echo} then Ctrl-C and measures until each shows.
     */
    static Numbers run(String name, String script, double interruptAt, java.util.function.Function<Byte, Pipeline> make)
            throws Exception {
        Files.createDirectories(HOME);
        var port = Processes.local();
        var id = new ProcessId("bench");
        byte mark = 'Z';
        var pipe = make.apply(mark);
        var bytes = new AtomicLong();
        var ended = new java.util.concurrent.atomic.AtomicBoolean();
        var launch = Launch.terminal(List.of("/bin/sh", "-c", script), HOME, new WindowSize(80, 24))
                .withEnvironment(Map.of("HOME", HOME.toString(), "TERM", "xterm-256color", "LANG", "en_US.UTF-8"));
        var runner = Thread.ofVirtual().start(() -> {
            try {
                port.run(id, launch, e -> {
                    if (e instanceof ProcessEvent.Output o) {
                        bytes.addAndGet(o.bytes().length);
                        pipe.output(o.bytes());
                    } else if (e instanceof ProcessEvent.Ended) {
                        if (pipe instanceof OffTheUiThread n) {
                            n.feed.close();
                        }
                        ended.set(true);
                    }
                });
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        var frames = new ArrayList<Double>();
        long start = System.nanoTime();
        long next = start;
        long maxBacklog = 0;
        double stopMs = -1;
        double echoMs = -1;
        long typedAt = 0;
        long stopAt = 0;
        boolean typed = false;
        while (true) {
            long now = System.nanoTime();
            if (now < next) {
                Thread.sleep(Math.max(0, (next - now) / 1_000_000), (int) ((next - now) % 1_000_000));
            }
            next += (long) (FRAME * 1e9);
            maxBacklog = Math.max(maxBacklog, pipe.backlog());
            long t0 = System.nanoTime();
            boolean changed = pipe.frame();
            if (changed) {
                TermCells.of(pipe.shown().screen(), PALETTE, 0, Optional.empty(), true);
            }
            double ms = (System.nanoTime() - t0) / 1e6;
            if (changed) {
                frames.add(ms);
            }
            double elapsed = (System.nanoTime() - start) / 1e9;
            if (interruptAt > 0 && !typed && elapsed >= interruptAt) {
                typed = true;
                typedAt = System.nanoTime();
                port.write(id, new byte[] {mark});
            }
            if (typed && echoMs < 0 && pipe.seen(mark)) {
                echoMs = (System.nanoTime() - typedAt) / 1e6;
            }
            if (typed && stopAt == 0 && (echoMs >= 0 || System.nanoTime() - typedAt > 3_000_000_000L)) {
                stopAt = System.nanoTime();
                port.write(id, new byte[] {3});
            }
            if (ended.get() && !changed && (pipe.backlog() == 0 || pipe instanceof OffTheUiThread)) {
                if (stopAt > 0) {
                    stopMs = (System.nanoTime() - stopAt) / 1e6;
                }
                break;
            }
            if (elapsed > 120) {
                port.stop(id);
            }
        }
        runner.join();
        double secs = (System.nanoTime() - start) / 1e9;
        long messages = pipe instanceof OnTheUiThread o ? o.messages : pipe instanceof OffTheUiThread n ? n.messages
                : frames.size();
        return new Numbers(name, bytes.get(), secs, messages, frames, maxBacklog, stopMs, echoMs);
    }

    static Path bigFile() throws IOException {
        var file = Path.of("/tmp/terminal-bench-50mb.txt");
        if (Files.exists(file) && Files.size(file) >= 50_000_000) {
            return file;
        }
        var rnd = new java.util.Random(7);
        var words = "the terminal screen value lotus parser state machine of a cell grid and scrollback tiếng Việt"
                .split(" ");
        try (var out = new java.io.BufferedWriter(Files.newBufferedWriter(file))) {
            long size = 0;
            while (size < 50_000_000) {
                var line = new StringBuilder();
                int target = 20 + rnd.nextInt(90);
                while (line.length() < target) {
                    line.append(words[rnd.nextInt(words.length)]).append(' ');
                }
                line.append('\n');
                out.write(line.toString());
                size += line.toString().getBytes(StandardCharsets.UTF_8).length;
            }
        }
        return file;
    }

    public static void main(String[] args) throws Exception {
        var which = args.length == 0 ? List.of("old") : Arrays.asList(args);
        System.out.printf(Locale.ROOT, "%s %s, %d cores, Java %s; frames every 16.7 ms; 80x24%n",
                System.getProperty("os.name"), System.getProperty("os.arch"), Runtime.getRuntime().availableProcessors(),
                System.getProperty("java.version"));
        var file = bigFile();
        var scripts = new java.util.LinkedHashMap<String, String>();
        scripts.put("seq 1 2000000", "seq 1 2000000");
        scripts.put("yes | head -n 3000000", "yes | head -n 3000000");
        scripts.put("cat 50 MB", "cat " + file);
        scripts.put("100k coloured lines", "awk 'BEGIN{for(i=0;i<100000;i++) printf \"\\033[3%dm[INFO]\\033[0m"
                + " \\033[1;34mmodule-%d\\033[0m compiling \\033[2msrc/main/java/Foo%d.java\\033[0m ok\\n\", i%8, i, i}'");
        scripts.put("find / (10 s)", "find / 2>/dev/null & p=$!; sleep 10; kill $p");
        for (var kind : which) {
            java.util.function.Function<Byte, Pipeline> make = switch (kind) {
                case "old" -> mark -> new OnTheUiThread(80, 24, mark);
                case "new" -> mark -> new OffTheUiThread(80, 24, mark);
                default -> throw new IllegalArgumentException(kind);
            };
            System.out.println("== " + kind);
            for (var e : scripts.entrySet()) {
                run(e.getKey(), e.getValue(), -1, make).print();
            }
            run("yes, ^C after 2 s", "yes", 2, make).print();
        }
    }
}
