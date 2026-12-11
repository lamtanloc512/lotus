package lotus.syntax;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import lotus.api.Rope;

/**
 * Times {@link SyntaxTree} on Java files, one line per file, medians in milliseconds (ADR 0122):
 * the first read, a read again, a reparse after typing or deleting one character, the colours of 80
 * lines there, the three together, the folds of the whole file and the ranges around a place. Run
 * with the libraries in {@code LOTUS_TREE_SITTER} and the files as arguments, a fresh JVM for each
 * file:
 *
 * <pre>
 * java --enable-native-access=ALL-UNNAMED -cp ... lotus.syntax.SyntaxBench Big.java
 * </pre>
 */
public final class SyntaxBench {

  private SyntaxBench() {}

  static final int EDITS = 400;
  static final int WINDOW = 80;

  public static void main(String[] args) throws Exception {
    var natives =
        TreeSitter.configured().orElseThrow(() -> new IllegalStateException("no natives"));
    for (var file : args) {
      var text = Rope.of(Files.readString(Path.of(file)));
      long t = System.nanoTime();
      var reader = TreeSitter.at(natives).orElseThrow().reader(Grammar.JAVA).orElseThrow();
      double load = ms(t);
      t = System.nanoTime();
      var tree = reader.read(text);
      double first = ms(t);
      var reads = new double[10];
      for (int i = 0; i < reads.length; i++) {
        t = System.nanoTime();
        reader.read(text);
        reads[i] = ms(t);
      }
      var reparse = new double[EDITS];
      var window = new double[EDITS];
      var key = new double[EDITS];
      var cur = text;
      int lines = text.lineCount();
      for (int i = 0; i < EDITS; i++) {
        int line = lines / 4 + (int) ((long) (i / 2) * 7919 % Math.max(1, lines / 2));
        int at = text.lineStart(line);
        while (at < cur.lineEnd(line) && Character.isWhitespace(cur.charAt(at))) {
          at++;
        }
        var next =
            i % 2 == 0 ? cur.replace(at, at, Rope.of("x")) : cur.replace(at, at + 1, Rope.empty());
        long a = System.nanoTime();
        tree = tree.next(next);
        long b = System.nanoTime();
        int top = Math.max(0, line - WINDOW / 2);
        tree.spans(top, Math.min(lines - 1, top + WINDOW - 1));
        long c = System.nanoTime();
        reparse[i] = (b - a) / 1e6;
        window[i] = (c - b) / 1e6;
        key[i] = (c - a) / 1e6;
        cur = next;
      }
      var folds = new double[10];
      int count = 0;
      for (int i = 0; i < folds.length; i++) {
        t = System.nanoTime();
        count = tree.folds().size();
        folds[i] = ms(t);
      }
      var around = new double[200];
      for (int i = 0; i < around.length; i++) {
        t = System.nanoTime();
        tree.around((int) ((long) i * 104729 % cur.length()));
        around[i] = ms(t);
      }
      System.out.printf(
          "%s lines=%d load=%.1f firstRead=%.1f read=%.2f reparse=%.3f (p95 %.3f) window=%.3f"
              + " keystroke=%.3f (p95 %.3f) folds=%.2f (%d) around=%.3f errors=%s live=%d%n",
          Path.of(file).getFileName(),
          lines,
          load,
          first,
          median(reads),
          median(reparse),
          pct(reparse, 0.95),
          median(window),
          median(key),
          pct(key, 0.95),
          median(folds),
          count,
          median(around),
          tree.hasError(),
          SyntaxTree.live());
    }
  }

  private static double ms(long t) {
    return (System.nanoTime() - t) / 1e6;
  }

  private static double median(double[] a) {
    return pct(a, 0.5);
  }

  private static double pct(double[] a, double p) {
    var s = a.clone();
    Arrays.sort(s);
    return s[Math.min(s.length - 1, (int) (p * s.length))];
  }
}
