package lotus.core.vt;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;

/**
 * How fast the parser and the screen take a stream, in megabytes per second. Run by hand after
 * {@code mvn -q -pl lotus-core -am test-compile}:
 * {@code java -cp lotus-core/target/classes:lotus-core/target/test-classes lotus.core.vt.VtBench}
 */
public final class VtBench {

    private VtBench() {
    }

    private static byte[] plainText(int megabytes) {
        var rnd = new Random(1);
        var words = new String[] {"the", "terminal", "screen", "value", "lotus", "parser", "state", "machine", "of", "a",
                "cell", "grid", "and", "scrollback", "tiếng", "Việt", "日本語"};
        var out = new ByteArrayOutputStream(megabytes << 20);
        while (out.size() < megabytes << 20) {
            var line = new StringBuilder();
            int target = 20 + rnd.nextInt(70);
            while (line.length() < target) {
                line.append(words[rnd.nextInt(words.length)]).append(' ');
            }
            out.writeBytes(line.toString().stripTrailing().getBytes(StandardCharsets.UTF_8));
            out.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    private static byte[] coloured(int megabytes) {
        var rnd = new Random(2);
        var out = new ByteArrayOutputStream(megabytes << 20);
        String[] sgr = {"\u001b[33m", "\u001b[1;36m", "\u001b[m", "\u001b[1;32m", "\u001b[38;5;208m", "\u001b[48;2;10;20;30m", "\u001b[0m"};
        while (out.size() < megabytes << 20) {
            for (int i = 0; i < 8; i++) {
                out.writeBytes(sgr[rnd.nextInt(sgr.length)].getBytes(StandardCharsets.UTF_8));
                out.writeBytes(("word" + rnd.nextInt(1000) + " ").getBytes(StandardCharsets.UTF_8));
            }
            out.writeBytes("\u001b[K\r\n".getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    private static double run(String name, byte[] data, int chunk, int cols, int rows, boolean screen) {
        double best = 0;
        for (int round = 0; round < 6; round++) {
            long t0 = System.nanoTime();
            Object sink;
            if (screen) {
                var t = Terminal.of(cols, rows);
                for (int off = 0; off < data.length; off += chunk) {
                    t = t.feed(data, off, Math.min(chunk, data.length - off));
                }
                sink = t.screen().text();
            } else {
                var p = VtParser.INITIAL;
                long n = 0;
                for (int off = 0; off < data.length; off += chunk) {
                    var parsed = p.feed(data, off, Math.min(chunk, data.length - off));
                    p = parsed.parser();
                    n += parsed.actions().size();
                }
                sink = n;
            }
            double secs = (System.nanoTime() - t0) / 1e9;
            double mbs = data.length / 1048576.0 / secs;
            if (round >= 2) {
                best = Math.max(best, mbs);
            }
            if (sink == null) {
                throw new AssertionError();
            }
        }
        System.out.printf("%-34s chunk %6d  %s %7.1f MB/s%n", name, chunk, screen ? "parse+screen" : "parse only  ", best);
        return best;
    }

    public static void main(String[] args) {
        int mb = args.length > 0 ? Integer.parseInt(args[0]) : 64;
        var plain = plainText(mb);
        var colour = coloured(mb);
        for (int chunk : new int[] {4096, 65536}) {
            run("plain text (cat)", plain, chunk, 80, 24, false);
            run("plain text (cat) 80x24", plain, chunk, 80, 24, true);
            run("plain text (cat) 200x50", plain, chunk, 200, 50, true);
            run("coloured (git log --color)", colour, chunk, 80, 24, false);
            run("coloured (git log --color) 80x24", colour, chunk, 80, 24, true);
        }
        System.out.println("java " + System.getProperty("java.version") + ", " + Runtime.getRuntime().availableProcessors()
                + " cores, " + System.getProperty("os.name") + " " + System.getProperty("os.arch"));
    }
}
