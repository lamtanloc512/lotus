package lotus.core.vt;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Bytes of heap per scrollback row, for plain and coloured lines at 80 and 200 columns. Not a test. Run after
 * {@code mvn -q -pl lotus-core -am test-compile}:
 * {@code java -cp lotus-api/target/classes:lotus-motion/target/classes:lotus-core/target/classes:lotus-core/target/test-classes lotus.core.vt.ScrollbackBench}
 */
public final class ScrollbackBench {

    private ScrollbackBench() {
    }

    private static long used() {
        var rt = Runtime.getRuntime();
        for (int i = 0; i < 6; i++) {
            System.gc();
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return rt.totalMemory() - rt.freeMemory();
    }

    static byte[] stream(int lines, boolean colour) {
        var out = new StringBuilder();
        for (int i = 0; i < lines; i++) {
            if (colour) {
                out.append("\u001b[3").append(i % 8).append("m[INFO]\u001b[0m \u001b[1;34mmodule-").append(i)
                        .append("\u001b[0m compiling \u001b[2msrc/main/java/Foo").append(i).append(".java\u001b[0m ok");
            } else {
                out.append("line ").append(i).append(" the quick brown fox jumps over the lazy dog, tiếng Việt");
            }
            out.append("\r\n");
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static void main(String[] args) {
        int limit = 10_000;
        for (int cols : new int[] {80, 200}) {
            for (boolean colour : new boolean[] {false, true}) {
                var data = stream(limit + 100, colour);
                long before = used();
                var screen = Terminal.of(Screen.blank(cols, 50, limit)).feed(data).screen();
                long after = used();
                int kept = screen.scrollbackSize();
                System.out.printf(Locale.ROOT, "%3d cols %-8s %6d rows kept: %6.0f bytes per row%n", cols,
                        colour ? "coloured" : "plain", kept, (after - before) / (double) kept);
                if (screen.text().isEmpty()) {
                    throw new AssertionError();
                }
                double best = Double.MAX_VALUE;
                for (int i = 0; i < 8; i++) {
                    long t0 = System.nanoTime();
                    var wider = screen.resize(cols + 7 + i, 50);
                    best = Math.min(best, (System.nanoTime() - t0) / 1e6);
                    if (wider.cols() != cols + 7 + i) {
                        throw new AssertionError();
                    }
                }
                System.out.printf(Locale.ROOT, "    resize (reflow of %d rows): %.1f ms%n", kept + 50, best);
            }
        }
    }
}
