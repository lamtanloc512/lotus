package lotus.api;

import java.io.IOException;
import java.io.StringReader;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Random;
import java.util.Set;
import java.util.function.IntConsumer;
import lotus.api.RopeTree.Leaf;
import lotus.api.RopeTree.Node;

/**
 * The tree-backed {@link Rope} against the String-backed reference ({@link StringRope}) on texts of
 * 1, 16 and 100 MB: building, a one-character insert in the middle, line lookup by offset and by
 * number, and cutting a screenful. Run by hand after {@code mvn -q -pl lotus-api test-compile}:
 * {@code java -cp
 * lotus-api/target/classes:lotus-api/target/test-classes:lotus-motion/target/classes
 * lotus.api.RopeBench [megabytes... | shapes]}
 *
 * <p>Times are the best of five rounds, per operation. {@link RopeBenchTest} runs the same code on
 * a small text and asserts only on the counts it returns, never on time.
 */
public final class RopeBench {

  private RopeBench() {}

  /** What an edit built, counted by identity against the version before. */
  record Counts(int nodes, int chars, int totalNodes) {}

  static Counts countEdit(Rope before, Rope after) {
    Set<Node> old = Collections.newSetFromMap(new IdentityHashMap<>());
    RopeTree.walk(before.root(), old::add);
    int[] made = new int[3];
    RopeTree.walk(
        after.root(),
        n -> {
          made[2]++;
          if (!old.contains(n)) {
            made[0]++;
            if (n instanceof Leaf l) {
              made[1] += l.length();
            }
          }
        });
    return new Counts(made[0], made[1], made[2]);
  }

  /** Lines of 20 to 90 letters and spaces, like source text, up to {@code units} code units. */
  static String text(int units) {
    var rnd = new Random(42);
    var words =
        new String[] {
          "the", "editor", "keeps", "its", "text", "as", "a", "rope", "of", "chunks", "and", "line",
          "breaks", "value", "state", "lotus", "tree", "node", "leaf", "summary", "offset", "caret"
        };
    var sb = new StringBuilder(units + 100);
    while (sb.length() < units) {
      int target = 20 + rnd.nextInt(70);
      int start = sb.length();
      while (sb.length() - start < target) {
        sb.append(words[rnd.nextInt(words.length)]).append(' ');
      }
      sb.setLength(sb.length() - 1);
      sb.append('\n');
    }
    sb.setLength(units);
    return sb.toString();
  }

  /**
   * Best average nanoseconds per call over five rounds of about {@code budgetMillis} each, after
   * one warm-up.
   */
  static double time(IntConsumer op, int minCalls, long budgetMillis) {
    op.accept(0);
    double best = Double.MAX_VALUE;
    for (int round = 0; round < 5; round++) {
      int calls = 0;
      long t0 = System.nanoTime();
      long spent;
      do {
        op.accept(calls++);
        spent = System.nanoTime() - t0;
      } while (calls < minCalls || spent < budgetMillis * 1_000_000);
      best = Math.min(best, (double) spent / calls);
    }
    return best;
  }

  private static String fmt(double ns) {
    if (ns >= 1e9) {
      return String.format("%.2f s", ns / 1e9);
    }
    if (ns >= 1e6) {
      return String.format("%.2f ms", ns / 1e6);
    }
    if (ns >= 1e3) {
      return String.format("%.2f us", ns / 1e3);
    }
    return String.format("%.0f ns", ns);
  }

  private static void row(String what, double tree, double reference) {
    System.out.printf(
        "  %-42s %12s %12s %9.1fx%n", what, fmt(tree), fmt(reference), reference / tree);
  }

  static void run(int units, long budgetMillis) throws IOException {
    var s = text(units);
    System.out.printf(
        "%n%d MB (%d units, %d lines)%n",
        units >> 20, units, s.chars().filter(c -> c == '\n').count() + 1);
    System.out.printf("  %-42s %12s %12s %10s%n", "", "tree", "String-backed", "speed-up");
    var rnd = new Random(1);

    Rope rope = Rope.of(s);
    StringRope ref = StringRope.of(s);
    row(
        "build from a String",
        time(i -> Rope.of(s), 1, budgetMillis),
        time(i -> StringRope.of(s), 1, budgetMillis));
    System.out.printf(
        "  %-42s %12s%n",
        "build through a Reader",
        fmt(
            time(
                i -> {
                  try {
                    Rope.read(new StringReader(s));
                  } catch (IOException e) {
                    throw new IllegalStateException(e);
                  }
                },
                1,
                budgetMillis)));

    int mid = units / 2;
    var typed = new Rope[] {rope};
    var typedRef = new StringRope[] {ref};
    var x = Rope.of("x");
    var xRef = StringRope.of("x");
    row(
        "insert one character in the middle",
        time(
            i -> {
              typed[0] = typed[0].replace(mid + i % 64, mid + i % 64, x);
            },
            200,
            budgetMillis),
        time(
            i -> {
              typedRef[0] = typedRef[0].replace(mid + i % 64, mid + i % 64, xRef);
            },
            1,
            budgetMillis));
    row(
        "delete one character in the middle",
        time(
            i -> {
              typed[0] = typed[0].replace(mid + i % 64, mid + i % 64 + 1, Rope.empty());
            },
            200,
            budgetMillis),
        time(
            i -> {
              typedRef[0] = typedRef[0].replace(mid + i % 64, mid + i % 64 + 1, StringRope.empty());
            },
            1,
            budgetMillis));

    int[] offsets = new int[4096];
    int[] lines = new int[4096];
    for (int i = 0; i < offsets.length; i++) {
      offsets[i] = rnd.nextInt(units);
      lines[i] = rnd.nextInt(rope.lineCount());
    }
    long[] sink = new long[1];
    row(
        "line of an offset",
        time(i -> sink[0] += rope.lineOf(offsets[i & 4095]), 4096, budgetMillis),
        time(i -> sink[0] += ref.lineOf(offsets[i & 4095]), 4096, budgetMillis));
    row(
        "start of a line",
        time(i -> sink[0] += rope.lineStart(lines[i & 4095]), 4096, budgetMillis),
        time(i -> sink[0] += ref.lineStart(lines[i & 4095]), 4096, budgetMillis));
    row(
        "character at an offset",
        time(i -> sink[0] += rope.charAt(offsets[i & 4095]), 4096, budgetMillis),
        time(i -> sink[0] += ref.charAt(offsets[i & 4095]), 4096, budgetMillis));
    row(
        "slice 50 lines",
        time(
            i -> {
              int l = Math.min(lines[i & 4095], rope.lineCount() - 51);
              sink[0] += rope.slice(rope.lineStart(l), rope.lineStart(l + 50)).length();
            },
            4096,
            budgetMillis),
        time(
            i -> {
              int l = Math.min(lines[i & 4095], ref.lineCount() - 51);
              sink[0] += ref.slice(ref.lineStart(l), ref.lineStart(l + 50)).length();
            },
            4096,
            budgetMillis));
    row(
        "slice 50 lines, as a String",
        time(
            i -> {
              int l = Math.min(lines[i & 4095], rope.lineCount() - 51);
              sink[0] += rope.slice(rope.lineStart(l), rope.lineStart(l + 50)).toString().length();
            },
            4096,
            budgetMillis),
        time(
            i -> {
              int l = Math.min(lines[i & 4095], ref.lineCount() - 51);
              sink[0] += ref.slice(ref.lineStart(l), ref.lineStart(l + 50)).toString().length();
            },
            4096,
            budgetMillis));

    var edited = rope.replace(mid, mid, x);
    var rewritten = rope.replace(mid, mid + 1, Rope.of(String.valueOf(s.charAt(mid))));
    var copy = new String(s.toCharArray());
    var copyRef = StringRope.of(copy);
    var same = Rope.of(s);
    row(
        "equals: one chunk rebuilt, same text",
        time(i -> sink[0] += rope.equals(rewritten) ? 1 : 0, 100, budgetMillis),
        time(i -> sink[0] += ref.equals(copyRef) ? 1 : 0, 1, budgetMillis));
    row(
        "equals: two equal texts, no shared nodes",
        time(i -> sink[0] += rope.equals(same) ? 1 : 0, 3, budgetMillis),
        time(i -> sink[0] += ref.equals(copyRef) ? 1 : 0, 3, budgetMillis));

    var c = countEdit(rope, edited);
    System.out.printf(
        "  one insert builds %d of %d nodes and copies %d units (reference: copies %d)%n",
        c.nodes(), c.totalNodes(), c.chars(), units);
    if (sink[0] == 42) {
      System.out.println();
    }
  }

  /**
   * The sweep that chose {@link RopeTree#DEFAULT}: one 16 MB text through several chunk sizes and
   * fan-outs.
   */
  static void shapes(long budgetMillis) {
    var s = text(16 << 20);
    var rnd = new Random(1);
    int[] offsets = new int[4096];
    for (int i = 0; i < offsets.length; i++) {
      offsets[i] = rnd.nextInt(s.length());
    }
    System.out.printf("%n16 MB through several tree shapes (min..max chunk, min..max children)%n");
    System.out.printf(
        "  %-24s %10s %10s %10s %10s %9s %9s %8s %8s%n",
        "shape", "build", "insert", "lineOf", "charAt", "nodes", "built", "copied", "height");
    long[] sink = new long[1];
    for (var shape :
        new RopeTree[] {
          new RopeTree(128, 512, 4, 8),
          new RopeTree(256, 1024, 8, 16),
          new RopeTree(512, 2048, 4, 8),
          new RopeTree(512, 2048, 8, 16),
          new RopeTree(512, 2048, 16, 32),
          new RopeTree(1024, 4096, 8, 16),
          new RopeTree(2048, 8192, 8, 16)
        }) {
      var rope = Rope.of(shape, s);
      var typed = new Rope[] {rope};
      var x = Rope.of(shape, "x");
      int mid = s.length() / 2;
      double build = time(i -> Rope.of(shape, s), 1, budgetMillis);
      double insert =
          time(i -> typed[0] = typed[0].replace(mid + i % 64, mid + i % 64, x), 200, budgetMillis);
      double lineOf = time(i -> sink[0] += rope.lineOf(offsets[i & 4095]), 4096, budgetMillis);
      double charAt = time(i -> sink[0] += rope.charAt(offsets[i & 4095]), 4096, budgetMillis);
      var counts = countEdit(rope, rope.replace(mid, mid, x));
      System.out.printf(
          "  %-24s %10s %10s %10s %10s %9d %9d %8d %8d%n",
          shape.minLeaf
              + ".."
              + shape.maxLeaf
              + ", "
              + shape.minChildren
              + ".."
              + shape.maxChildren,
          fmt(build),
          fmt(insert),
          fmt(lineOf),
          fmt(charAt),
          counts.totalNodes(),
          counts.nodes(),
          counts.chars(),
          rope.root().height());
    }
    if (sink[0] == 42) {
      System.out.println();
    }
  }

  public static void main(String[] args) throws IOException {
    System.out.printf(
        "%s, %s %s, %d cores, max heap %d MB%n",
        System.getProperty("os.name"),
        System.getProperty("java.vm.name"),
        System.getProperty("java.version"),
        Runtime.getRuntime().availableProcessors(),
        Runtime.getRuntime().maxMemory() >> 20);
    if (args.length == 0) {
      args = new String[] {"1", "16", "100"};
    }
    for (var a : args) {
      if (a.equals("shapes")) {
        shapes(300);
        continue;
      }
      run(Integer.parseInt(a) << 20, 300);
    }
  }
}
