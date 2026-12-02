package spike.syntax;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * SPIKE (task 5.1). Measures one engine on one file in a fresh JVM:
 * {@code Bench <ts|tm|lexer> <java|typescript> <file> [dump first last]}.
 *
 * <ul>
 *   <li>load: grammar (and native library, query) ready</li>
 *   <li>screen: open the file and colour lines 0..59, cold</li>
 *   <li>all: colour every line, cold, counted from the open</li>
 *   <li>allWarm: open and colour every line again, median of 10 after the cold run; openWarm: the open alone
 *       (tree-sitter's full parse)</li>
 *   <li>frame: colour a 60-line window again with nothing changed, median of 200</li>
 *   <li>edit: type one character mid-file (or delete it) and colour the 60-line window around it; the first
 *       one, then median and p95 of 400</li>
 *   <li>comment: type {@code /*} at the start of the line a quarter down and colour the 60-line window around
 *       it; then colour down to the last line</li>
 *   <li>heapGrammar: Java heap after GC retained by loading the grammar (includes classes' static data)</li>
 *   <li>heapDoc, nativeDoc: Java heap after GC and C malloc in use retained by the open, coloured file,
 *       measured warm by swapping it for an empty one</li>
 * </ul>
 */
public final class Bench {

    static final int WINDOW = 60;

    public static void main(String[] args) throws Throwable {
        var work = Path.of(System.getProperty("spike.work", "spike/syntax/work"));
        var option = args[0];
        var language = args[1];
        var text = Files.readString(Path.of(args[2]));
        Engine engine = switch (option) {
            case "ts" -> new TreeSitterEngine(work);
            case "tm" -> new TextMateEngine(work);
            case "lexer" -> new LexerEngine();
            default -> throw new IllegalArgumentException("ts, tm or lexer: " + option);
        };
        var doc = Doc.of(text);

        if (args.length > 3 && args[3].equals("dump")) {
            engine.load(language);
            engine.open(doc);
            int first = Integer.parseInt(args[4]);
            int last = Integer.parseInt(args[5]);
            engine.rows(0, last);
            var lines = engine.debug(first, last);
            for (int i = 0; i < lines.size(); i++) {
                System.out.printf("%5d %s%n      %s%n", first + i, doc.line(first + i), lines.get(i));
            }
            System.out.println(engine.note());
            return;
        }

        var m0 = Mem.now();
        long t = System.nanoTime();
        engine.load(language);
        double load = ms(t);
        var m1 = Mem.now();

        t = System.nanoTime();
        engine.open(doc);
        engine.rows(0, WINDOW - 1);
        double screen = ms(t);
        engine.rows(WINDOW, doc.lines() - 1);
        double all = ms(t);

        var warm = new double[10];
        var opens = new double[10];
        for (int i = 0; i < warm.length; i++) {
            t = System.nanoTime();
            engine.open(doc);
            opens[i] = ms(t);
            engine.rows(0, doc.lines() - 1);
            warm[i] = ms(t);
        }

        int mid = doc.lines() / 2;
        var frames = new double[200];
        for (int i = 0; i < frames.length; i++) {
            t = System.nanoTime();
            engine.rows(mid, mid + WINDOW - 1);
            frames[i] = ms(t);
        }

        var edits = new double[400];
        var spots = spots(doc, edits.length / 2);
        for (int i = 0; i < spots.length; i++) {
            int at = spots[i];
            var typed = doc.replace(at, 0, "x");
            edits[2 * i] = timeEdit(engine, doc, typed, at, 0, "x");
            edits[2 * i + 1] = timeEdit(engine, typed, doc, at, 1, "");
        }

        int quarter = doc.lines() / 4;
        int open = doc.start(quarter);
        var commented = doc.replace(open, 0, "/*");
        t = System.nanoTime();
        engine.edit(doc, commented, open, 0, "/*");
        engine.rows(quarter - 20, quarter + WINDOW - 21);
        double comment = ms(t);
        t = System.nanoTime();
        engine.rows(quarter + WINDOW - 20, commented.lines() - 1);
        double commentToEnd = ms(t);
        var commentNote = engine.note();
        engine.edit(commented, doc, open, 2, "");
        engine.rows(0, doc.lines() - 1);

        var m2 = Mem.now();
        engine.open(Doc.of(""));
        engine.rows(0, 0);
        var m3 = Mem.now();

        System.out.printf(Locale.ROOT,
                "%s %s lines=%d load=%.1fms screen=%.1fms all=%.1fms allWarm=%.1fms openWarm=%.1fms frame=%.3fms "
                        + "firstEdit=%.3fms edit=%.3fms editP95=%.3fms comment=%.1fms commentToEnd=%.1fms "
                        + "heapGrammar=%.1fMB heapDoc=%.2fMB nativeDoc=%.2fMB %s%n",
                option, language, doc.lines(), load, screen, all, median(warm), median(opens), median(frames), edits[0],
                median(edits), p95(edits), comment, commentToEnd,
                mb(m1.heap() - m0.heap()), mb(m2.heap() - m3.heap()), mb(m2.malloc() - m3.malloc()), commentNote);
    }

    private static double timeEdit(Engine engine, Doc before, Doc after, int at, int removed, String inserted) {
        long t = System.nanoTime();
        engine.edit(before, after, at, removed, inserted);
        int line = after.lineOf(at);
        int first = Math.max(0, line - 20);
        engine.rows(first, Math.min(after.lines() - 1, first + WINDOW - 1));
        return ms(t);
    }

    /** Offsets of the first non-blank character of lines spread over the middle half of the file. */
    private static int[] spots(Doc doc, int n) {
        int primeStride = 7919;
        var out = new int[n];
        int from = doc.lines() / 4;
        int span = doc.lines() / 2;
        for (int i = 0; i < n; i++) {
            int line = from + (int) ((long) i * primeStride % span);
            int at = doc.start(line);
            while (at < doc.end(line) && Character.isWhitespace(doc.text().charAt(at))) {
                at++;
            }
            out[i] = at;
        }
        return out;
    }

    private static double ms(long since) {
        return (System.nanoTime() - since) / 1e6;
    }

    private static double median(double[] xs) {
        var s = xs.clone();
        Arrays.sort(s);
        return s[s.length / 2];
    }

    private static double p95(double[] xs) {
        var s = xs.clone();
        Arrays.sort(s);
        return s[(int) (s.length * 0.95)];
    }

    private static double mb(long bytes) {
        return bytes / 1048576.0;
    }

    /** Java heap after GC, and bytes in use in the C heap (macOS {@code malloc_zone_statistics}). */
    record Mem(long heap, long malloc) {

        private static final MethodHandle STATS = Linker.nativeLinker().downcallHandle(
                Linker.nativeLinker().defaultLookup().find("malloc_zone_statistics").orElseThrow(),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS));

        static Mem now() throws Throwable {
            var rt = Runtime.getRuntime();
            for (int i = 0; i < 3; i++) {
                System.gc();
                Thread.sleep(50);
            }
            long heap = rt.totalMemory() - rt.freeMemory();
            try (var arena = Arena.ofConfined()) {
                MemorySegment s = arena.allocate(32);
                STATS.invokeExact(MemorySegment.NULL, s);
                return new Mem(heap, s.get(ValueLayout.JAVA_LONG, 8));
            }
        }
    }
}
