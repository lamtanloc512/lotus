package lotus.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs one command line and waits for it for at most a time limit. Engine: starts a process and a virtual thread that
 * drains its output, keeping the first and the last {@value #KEEP} bytes; a process that outlives the limit is killed
 * with its descendants and reported as an {@link IOException}, so the caller never waits on a hung network.
 */
final class GitProcess {

    /** How many bytes of the start and of the end of the output are kept. */
    static final int KEEP = 2048;

    private GitProcess() {
    }

    /** Runs {@code command} in {@code dir} ({@code null} for the current folder); fails with its output when it exits non-zero. */
    static void run(List<String> command, Path dir, Duration limit) throws IOException {
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        if (dir != null) {
            builder.directory(dir.toFile());
        }
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        builder.environment().put("GIT_ASKPASS", "echo");
        var process = builder.start();
        var said = new Said();
        var reader = Thread.ofVirtual().start(() -> said.drain(process.getInputStream()));
        try {
            if (!process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                kill(process);
                throw new IOException(command.get(0) + " took too long (timed out after " + limit.toSeconds() + " s)");
            }
            reader.join(Duration.ofSeconds(5));
        } catch (InterruptedException e) {
            kill(process);
            Thread.currentThread().interrupt();
            throw new IOException("stopped");
        }
        if (process.exitValue() != 0) {
            throw new IOException(name(command) + " failed: "
                    + said.text());
        }
    }

    private static String name(List<String> command) {
        int i = 1;
        while (i < command.size() && command.get(i).equals("-c")) {
            i += 2;
        }
        return command.get(0) + (i < command.size() ? " " + command.get(i) : "");
    }

    private static void kill(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static final class Said {
        private final byte[] head = new byte[KEEP];
        private final byte[] tail = new byte[KEEP];
        private int headLength;
        private long total;

        synchronized void accept(byte[] buf, int n) {
            for (int i = 0; i < n; i++) {
                if (headLength < KEEP) {
                    head[headLength++] = buf[i];
                }
                tail[(int) ((total + i) % KEEP)] = buf[i];
            }
            total += n;
        }

        void drain(InputStream in) {
            var buf = new byte[8192];
            try (in) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    accept(buf, n);
                }
            } catch (IOException ignored) {
                return;
            }
        }

        synchronized String text() {
            var out = new ByteArrayOutputStream();
            out.write(head, 0, headLength);
            if (total > KEEP) {
                var kept = (int) Math.min(total - KEEP, KEEP);
                var start = (int) ((total - kept) % KEEP);
                var gap = total - KEEP - kept;
                if (gap > 0) {
                    out.writeBytes("\n...\n".getBytes(StandardCharsets.UTF_8));
                }
                for (int i = 0; i < kept; i++) {
                    out.write(tail[(start + i) % KEEP]);
                }
            }
            return out.toString(StandardCharsets.UTF_8).strip();
        }
    }
}
