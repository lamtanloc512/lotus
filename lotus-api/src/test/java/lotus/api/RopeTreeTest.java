package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import lotus.api.RopeTree.Branch;
import lotus.api.RopeTree.Leaf;
import lotus.api.RopeTree.Node;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Tuple;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The tree behind {@link Rope}: its shape invariants, its agreement with a plain {@link String} through every
 * route that builds a rope, how much of a rope an edit shares with the version before, and equality between
 * ropes of one text built differently.
 *
 * <p>The properties use small tree shapes (chunks of 2 to 8 units, 2 to 4 children) so that texts of a few
 * hundred units are already six or seven levels deep; the examples at the end run the real shape on texts of
 * megabytes.
 */
class RopeTreeTest {

    private static final RopeTree TINY = new RopeTree(2, 8, 2, 4);
    private static final RopeTree SMALL = new RopeTree(4, 16, 3, 6);
    private static final RopeTree ODD = new RopeTree(3, 11, 2, 5);
    private static final RopeTree[] SHAPES = {TINY, SMALL, ODD, RopeTree.DEFAULT};

    /** Nodes an edit may build, per level of the new tree: the worst seen is 2.6, from two cuts and two joins. */
    private static final int FRESH_PER_LEVEL = 8;

    // ---------------------------------------------------------------- generators

    private static final String[] MIXED = {"a", "b", "c", "\n", "\n", "日", "\r", "xyzzy", "\uD83D\uDE00", "\uD83D", "\uDE00"};
    private static final String[] SURROGATES = {"\uD83D\uDE00", "\uD83D", "\uDE00", "\uD83D\uDE00", "a"};

    private static Arbitrary<String> join(Arbitrary<String> token, int maxTokens) {
        return token.list().ofMaxSize(maxTokens).map(l -> String.join("", l));
    }

    /** Mixed text, text without line breaks, only line breaks, empty text, and text heavy in surrogates. */
    @Provide
    Arbitrary<String> texts() {
        return textsUpTo(400);
    }

    private static Arbitrary<String> textsUpTo(int maxTokens) {
        return Arbitraries.frequencyOf(
                Tuple.of(6, join(Arbitraries.of(MIXED), maxTokens)),
                Tuple.of(2, join(Arbitraries.of("a", "b", "日", "xyzzy", "\uD83D\uDE00"), maxTokens)),
                Tuple.of(1, join(Arbitraries.of("\n"), maxTokens)),
                Tuple.of(1, Arbitraries.just("")),
                Tuple.of(3, join(Arbitraries.of(SURROGATES), maxTokens)));
    }

    @Provide
    Arbitrary<Integer> shapes() {
        return Arbitraries.integers().between(0, SHAPES.length - 1);
    }

    private record Op(int kind, int x, int y, String text, int route) {
    }

    @Provide
    Arbitrary<List<Op>> ops() {
        var op = Combinators.combine(Arbitraries.integers().between(0, 9), Arbitraries.integers().between(0, 1_000_000),
                Arbitraries.integers().between(0, 1_000_000), textsUpTo(30), Arbitraries.integers().between(0, 5))
                .as(Op::new);
        return op.list().ofMaxSize(40);
    }

    // ---------------------------------------------------------------- routes

    private static final int ROUTES = 6;

    /** Builds the text {@code s} in the shape, by one of the ways a rope can come about. */
    private static Rope build(RopeTree shape, String s, int route, long seed) {
        var rnd = new Random(seed);
        switch (route % ROUTES) {
            case 1 -> {
                var b = Rope.builder(shape);
                for (int i = 0; i < s.length(); ) {
                    int k = Math.min(s.length() - i, 1 + rnd.nextInt(shape.maxLeaf * 2));
                    b.append(s.substring(i, i + k));
                    i += k;
                }
                return b.build();
            }
            case 2 -> {
                var b = Rope.builder(shape);
                for (int i = 0; i < s.length(); ) {
                    int k = Math.min(s.length() - i, 1 + rnd.nextInt(shape.maxLeaf * 2));
                    b.append(new StringBuilder(s.substring(i, i + k)));
                    i += k;
                }
                return b.build();
            }
            case 3 -> {
                try {
                    var b = Rope.builder(shape);
                    b.append(trickle(s, rnd));
                    return b.build();
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            }
            case 4 -> {
                var r = Rope.of(shape, "");
                for (int i = 0; i < s.length(); ) {
                    int k = Math.min(s.length() - i, 1 + rnd.nextInt(20));
                    r = r.concat(Rope.of(shape, s.substring(i, i + k)));
                    i += k;
                }
                return r;
            }
            case 5 -> {
                var wide = Rope.of(shape, "<<" + s + ">>");
                return wide.slice(2, 2 + s.length());
            }
            default -> {
                return Rope.of(shape, s);
            }
        }
    }

    /** A reader that hands out the text in random small pieces, as a file does. */
    private static Reader trickle(String s, Random rnd) {
        return new Reader() {
            private final StringReader in = new StringReader(s);

            @Override
            public int read(char[] buf, int off, int len) throws IOException {
                return in.read(buf, off, Math.min(len, 1 + rnd.nextInt(30)));
            }

            @Override
            public void close() {
            }
        };
    }

    // ---------------------------------------------------------------- the String model

    /** What every public method must answer for a text, computed from a plain string. */
    private static void verify(Rope r, String m, Random rnd, int sampled) {
        r.check();
        assertThat(r.length()).isEqualTo(m.length());
        assertThat(r.toString()).isEqualTo(m);
        assertThat(r.hashCode()).isEqualTo(m.hashCode());
        assertThat(r.isEmpty()).isEqualTo(m.isEmpty());
        assertThat(r).isEqualTo(Rope.of(m));
        assertThat(Rope.of(TINY, m)).isEqualTo(r);
        assertThat(r.equals(Rope.of(m + "x"))).isFalse();
        if (!m.isEmpty()) {
            var flipped = m.substring(0, m.length() - 1) + (char) (m.charAt(m.length() - 1) ^ 1);
            assertThat(r.equals(Rope.of(flipped))).isFalse();
        }
        int[] starts = lineStarts(m);
        assertThat(r.lineCount()).isEqualTo(starts.length);
        int n = m.length();
        boolean all = n + 1 <= sampled;
        for (int k = 0; k <= (all ? n : sampled); k++) {
            int o = all ? k : (k == 0 ? 0 : k == 1 ? n : rnd.nextInt(n + 1));
            if (o < n) {
                assertThat(r.charAt(o)).as("charAt(%d)", o).isEqualTo(m.charAt(o));
            }
            int line = lineOfModel(starts, o);
            assertThat(r.lineOf(o)).as("lineOf(%d)", o).isEqualTo(line);
            assertThat(r.offsetOf(line, o - starts[line])).isEqualTo(o);
        }
        for (int k = 0; k < (starts.length <= sampled ? starts.length : sampled); k++) {
            int line = starts.length <= sampled ? k : (k == 0 ? 0 : k == 1 ? starts.length - 1 : rnd.nextInt(starts.length));
            int end = line + 1 < starts.length ? starts[line + 1] - 1 : n;
            assertThat(r.lineStart(line)).as("lineStart(%d)", line).isEqualTo(starts[line]);
            assertThat(r.lineEnd(line)).as("lineEnd(%d)", line).isEqualTo(end);
            assertThat(r.offsetOf(line, Integer.MAX_VALUE)).isEqualTo(end);
        }
        assertThat(r.offsetOf(starts.length + 3, 0)).isEqualTo(n);
        for (int k = 0; k < Math.min(sampled, 12); k++) {
            int from = rnd.nextInt(n + 1);
            int to = from + rnd.nextInt(n - from + 1);
            var s = r.slice(from, to);
            s.check();
            assertThat(s.toString()).isEqualTo(m.substring(from, to));
        }
        assertThatThrownBy(() -> r.slice(0, n + 1)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> r.charAt(n)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> r.lineOf(n + 1)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    private static int[] lineStarts(String m) {
        var out = new ArrayList<Integer>();
        out.add(0);
        for (int i = 0; i < m.length(); i++) {
            if (m.charAt(i) == '\n') {
                out.add(i + 1);
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int lineOfModel(int[] starts, int offset) {
        int line = 0;
        while (line + 1 < starts.length && starts[line + 1] <= offset) {
            line++;
        }
        return line;
    }

    // ---------------------------------------------------------------- counting nodes

    private static Set<Node> nodes(Rope r) {
        Set<Node> out = Collections.newSetFromMap(new IdentityHashMap<>());
        RopeTree.walk(r.root(), out::add);
        return out;
    }

    /** The nodes of {@code result} that are in none of {@code sources}, compared by identity. */
    private static List<Node> fresh(Rope result, Rope... sources) {
        Set<Node> old = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var s : sources) {
            RopeTree.walk(s.root(), old::add);
        }
        var out = new ArrayList<Node>();
        RopeTree.walk(result.root(), n -> {
            if (!old.contains(n)) {
                out.add(n);
            }
        });
        return out;
    }

    private static int charsIn(List<Node> nodes) {
        return nodes.stream().mapToInt(n -> n instanceof Leaf l ? l.length() : 0).sum();
    }

    private static int height(Rope r) {
        return r.root().height();
    }

    private static void assertShared(Rope result, String what, Rope... sources) {
        int bound = FRESH_PER_LEVEL * (height(result) + 2);
        assertThat(fresh(result, sources)).as("nodes %s built beyond its sources, height %d", what, height(result))
                .hasSizeLessThanOrEqualTo(bound);
    }

    // ---------------------------------------------------------------- properties

    @Property(tries = 400)
    void everyRouteBuildsTheSameTextAndAValidTree(@ForAll("shapes") int shape, @ForAll("texts") String s,
                                                  @ForAll @IntRange(max = 5) int route, @ForAll long seed) {
        var tree = SHAPES[shape];
        var r = build(tree, s, route, seed);
        verify(r, s, new Random(seed), 300);
        assertThat(height(r)).isLessThanOrEqualTo(1 + log(Math.max(1, r.length() / tree.minLeaf), tree.minChildren));
    }

    private static int log(int n, int base) {
        int h = 0;
        for (long p = 1; p < n; p *= base) {
            h++;
        }
        return h;
    }

    @Property(tries = 600)
    void longRandomEditsAgreeWithAStringAtEveryStep(@ForAll("shapes") int shape, @ForAll("texts") String start,
                                                    @ForAll @IntRange(max = 5) int route, @ForAll long seed,
                                                    @ForAll("ops") List<Op> ops) {
        var tree = SHAPES[shape];
        var rnd = new Random(seed);
        var rope = build(tree, start, route, seed);
        var model = start;
        record Version(Rope rope, String text) {
        }
        var history = new ArrayList<Version>();
        history.add(new Version(rope, model));
        for (var op : ops) {
            int n = model.length();
            int from = op.x() % (n + 1);
            int to = from + op.y() % (n - from + 1);
            var piece = build(tree, op.text(), op.route(), rnd.nextLong());
            Rope next;
            String nextModel;
            String what;
            switch (op.kind()) {
                case 0 -> {
                    what = "replace";
                    next = rope.replace(from, to, piece);
                    nextModel = model.substring(0, from) + op.text() + model.substring(to);
                }
                case 1 -> {
                    what = "insert";
                    var many = op.text().repeat(1 + op.y() % 25);
                    piece = build(tree, many, op.route(), op.x());
                    next = rope.replace(from, from, piece);
                    nextModel = model.substring(0, from) + many + model.substring(from);
                }
                case 2 -> {
                    what = "delete";
                    next = rope.replace(from, to, Rope.empty());
                    nextModel = model.substring(0, from) + model.substring(to);
                }
                case 3 -> {
                    what = "slice";
                    next = rope.slice(from, to);
                    nextModel = model.substring(from, to);
                }
                case 4 -> {
                    what = "append";
                    next = rope.concat(piece);
                    nextModel = model + op.text();
                }
                case 5 -> {
                    what = "prepend";
                    next = piece.concat(rope);
                    nextModel = op.text() + model;
                }
                case 6 -> {
                    what = "concat of an older version";
                    var old = history.get(op.x() % history.size());
                    next = rope.concat(old.rope());
                    nextModel = model + old.text();
                    assertShared(next, what, rope, old.rope());
                    if (nextModel.length() > 12000) {
                        continue;
                    }
                    verify(next, nextModel, rnd, 400);
                    rope = next;
                    model = nextModel;
                    history.add(new Version(rope, model));
                    continue;
                }
                case 7 -> {
                    what = "rotate";
                    next = rope.slice(from, n).concat(rope.slice(0, from));
                    nextModel = model.substring(from) + model.substring(0, from);
                }
                case 8 -> {
                    what = "rebuild";
                    next = build(tree, model, op.route(), rnd.nextLong());
                    nextModel = model;
                    assertThat(next).isEqualTo(rope);
                    assertThat(rope).isEqualTo(next);
                }
                default -> {
                    what = "undo to an older version";
                    var old = history.get(op.x() % history.size());
                    next = old.rope();
                    piece = old.rope();
                    nextModel = old.text();
                }
            }
            if (nextModel.length() > 12000) {
                continue;
            }
            if (!what.equals("rebuild")) {
                assertShared(next, what, rope, piece);
            }
            verify(next, nextModel, rnd, 400);
            rope = next;
            model = nextModel;
            history.add(new Version(rope, model));
        }
        for (var v : history) {
            assertThat(v.rope().toString()).as("an old version is untouched").isEqualTo(v.text());
            v.rope().check();
        }
    }

    @Property(tries = 200)
    void everyPartitionOfAnyTextBuildsTheSameTree(@ForAll("shapes") int shape, @ForAll("texts") String s,
                                                  @ForAll long seed) throws IOException {
        var tree = SHAPES[shape];
        var viaString = Rope.of(tree, s);
        var viaReader = Rope.builder(tree).append(trickle(s, new Random(seed))).build();
        var viaChunks = build(tree, s, 1, seed);
        var viaRope = Rope.builder(tree).append(viaString.slice(0, s.length() / 2)).append(viaString.slice(s.length() / 2, s.length())).build();
        for (var r : List.of(viaReader, viaChunks, viaRope)) {
            r.check();
            assertThat(r).isEqualTo(viaString);
            assertThat(viaString).isEqualTo(r);
            assertThat(r.hashCode()).isEqualTo(viaString.hashCode()).isEqualTo(s.hashCode());
        }
    }

    @Property(tries = 300)
    void aSingleEditSharesAllButAPathOfNodes(@ForAll("shapes") int shape, @ForAll @IntRange(min = 200, max = 3000) int size,
                                             @ForAll @IntRange(max = 1_000_000) int at, @ForAll("texts") String insert,
                                             @ForAll long seed) {
        var tree = SHAPES[shape];
        var rnd = new Random(seed);
        var sb = new StringBuilder();
        while (sb.length() < size) {
            sb.append(MIXED[rnd.nextInt(MIXED.length)]).append(rnd.nextInt(3) == 0 ? "\n" : "");
        }
        var before = Rope.of(tree, sb);
        int from = at % (before.length() + 1);
        int to = Math.min(before.length(), from + rnd.nextInt(4));
        var piece = Rope.of(tree, insert.length() > 40 ? insert.substring(0, 40) : insert);
        var after = before.replace(from, to, piece);
        after.check();
        assertShared(after, "a replace", before, piece);
        assertThat(charsIn(fresh(after, before, piece))).isLessThanOrEqualTo(6 * tree.maxLeaf + piece.length());
        assertThat(after.length()).isEqualTo(before.length() - (to - from) + piece.length());
    }

    @Property(tries = 300)
    void equalRopesBuiltDifferentlyAreEqualAndHashTheSame(@ForAll("shapes") int shape, @ForAll("shapes") int other,
                                                          @ForAll("texts") String s, @ForAll @IntRange(max = 5) int r1,
                                                          @ForAll @IntRange(max = 5) int r2, @ForAll long seed) {
        var a = build(SHAPES[shape], s, r1, seed);
        var b = build(SHAPES[other], s, r2, seed + 1);
        assertThat(a).isEqualTo(b);
        assertThat(b).isEqualTo(a);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
        var edited = a.replace(0, 0, Rope.of("x")).replace(0, 1, Rope.empty());
        assertThat(edited).isEqualTo(b);
        assertThat(edited.hashCode()).isEqualTo(b.hashCode());
        if (!s.isEmpty()) {
            var changed = b.replace(s.length() / 2, s.length() / 2 + 1, Rope.of("\u0001"));
            assertThat(a.equals(changed)).isEqualTo(s.charAt(s.length() / 2) == '\u0001');
        }
    }

    // ---------------------------------------------------------------- examples

    @Example
    void theTinyShapeIsSeveralLevelsDeep() {
        var r = Rope.of(TINY, "abcdefghij\n".repeat(600));
        r.check();
        assertThat(height(r)).isGreaterThanOrEqualTo(5);
        var edited = r;
        for (int i = 0; i < 200; i++) {
            edited = edited.replace(i * 7 % edited.length(), i * 7 % edited.length() + i % 3, Rope.of(TINY, "é" + "\uD83D\uDE00".repeat(i % 4)));
            edited.check();
        }
        assertThat(height(edited)).isGreaterThanOrEqualTo(5);
    }

    @Example
    void aPairIsNeverSplitWhateverTheChunkBoundaries() {
        for (var shape : SHAPES) {
            for (int p = 0; p < 40; p++) {
                for (int q = 0; q < 40; q += (shape == RopeTree.DEFAULT ? 7 : 1)) {
                    int pad = shape == RopeTree.DEFAULT ? shape.maxLeaf : 1;
                    var left = Rope.of(shape, "a".repeat(p * pad / 3 + p) + "\uD83D");
                    var right = Rope.of(shape, "\uDE00" + "b\n".repeat(q * pad / 6 + q));
                    var joined = left.concat(right);
                    joined.check();
                    assertThat(joined.toString()).isEqualTo(left.toString() + right);
                    var edited = Rope.of(shape, "x".repeat(p) + "\uD83D" + "y".repeat(q)).replace(p + 1, p + 1, Rope.of(shape, "\uDE00".repeat(3)));
                    edited.check();
                    var cut = joined.slice(0, left.length()).concat(joined.slice(left.length(), joined.length()));
                    cut.check();
                    assertThat(cut).isEqualTo(joined);
                }
            }
        }
    }

    @Example
    void mergingAShortChunkIntoAFullOneNeverCutsThroughAPairInTheMiddle() {
        int merged = 0;
        for (var shape : SHAPES) {
            int longest = shape.maxLeaf - 1;
            for (int small = 1; small < shape.minLeaf; small += shape.minLeaf < 8 ? 1 : shape.minLeaf / 4) {
                int middle = (small + longest) / 2;
                for (boolean shortLast : new boolean[] {false, true}) {
                    for (int d = -3; d <= 3; d++) {
                        int p = Math.max(0, Math.min(longest - 2, middle - (shortLast ? 0 : small) + d));
                        var full = "y".repeat(p) + "\uD83D\uDE00" + "z".repeat(longest - p - 2);
                        var a = Rope.of(shape, "x".repeat(small));
                        var b = Rope.of(shape, full);
                        assertThat(height(b)).as("one chunk").isZero();
                        var joined = shortLast ? b.concat(a) : a.concat(b);
                        joined.check();
                        assertThat(joined.toString()).isEqualTo(shortLast ? full + "x".repeat(small) : "x".repeat(small) + full);
                        if (small + longest > shape.maxLeaf) {
                            merged++;
                            assertThat(height(joined)).as("two chunks under one branch").isEqualTo(1);
                        }
                    }
                }
            }
        }
        assertThat(merged).isGreaterThan(50);
    }

    @Example
    void textsMadeOfOnlyHighSurrogatesOrOnlyLowOnesCanBeJoinedAndCut() {
        var highs = Rope.of(TINY, "\uD83D".repeat(50));
        var lows = Rope.of(TINY, "\uDE00".repeat(50));
        for (int i = 0; i <= 50; i += 7) {
            var r = highs.slice(0, i).concat(lows.slice(0, 50 - i)).concat(highs).concat(lows);
            r.check();
            assertThat(r.length()).isEqualTo(150);
        }
    }

    @Example
    void emptyTextLonelyLineBreaksAndTextWithoutBreaksAreValid() {
        for (var shape : SHAPES) {
            for (var s : new String[] {"", "\n", "\n".repeat(5000), "q".repeat(5000), "q".repeat(shape.maxLeaf), "q".repeat(shape.maxLeaf + 1), "\uD83D"}) {
                var r = Rope.of(shape, s);
                verify(r, s, new Random(1), 200);
            }
        }
        assertThat(Rope.of("").lineCount()).isEqualTo(1);
        Rope.empty().check();
    }

    @Example
    void checkRejectsEachBrokenShape() {
        var t = TINY;
        Leaf small = new Leaf("a");
        Leaf ok = new Leaf("abcd");
        Leaf big = new Leaf("a".repeat(9));
        assertThatThrownBy(() -> t.check(new Branch(new Node[] {ok, small}))).hasMessageContaining("shorter than minLeaf");
        assertThatThrownBy(() -> t.check(new Branch(new Node[] {ok, big}))).hasMessageContaining("longer than maxLeaf");
        assertThatThrownBy(() -> t.check(big)).hasMessageContaining("longer than maxLeaf");
        assertThatThrownBy(() -> t.check(new Branch(new Node[] {new Branch(new Node[] {ok, ok}), ok})))
                .hasMessageContaining("different depths");
        assertThatThrownBy(() -> t.check(new Branch(new Node[] {ok}))).hasMessageContaining("fewer than two");
        var five = new Node[] {ok, ok, ok, ok, ok};
        assertThatThrownBy(() -> t.check(new Branch(five))).hasMessageContaining("more than maxChildren");
        var thin = new Branch(new Node[] {ok, ok});
        t.check(new Branch(new Node[] {thin, thin, thin}));
        assertThatThrownBy(() -> t.check(new Branch(new Node[] {new Branch(new Node[] {ok}), thin})))
                .hasMessageContaining("fewer than minChildren");
        assertThatThrownBy(() -> t.check(new Branch(new Node[] {new Leaf("ab\uD83D"), new Leaf("\uDE00cd")})))
                .hasMessageContaining("surrogate");
        assertThatThrownBy(() -> t.check(new Branch(new Node[] {new Leaf(""), ok}))).hasMessageContaining("shorter than minLeaf");
        assertThatThrownBy(() -> new RopeTree(4, 9, 2, 4)).isInstanceOf(IllegalArgumentException.class);
    }

    @Example
    void everyReadOfOneVersionAgreesAcrossThreads() {
        var text = "line of text, with an accent é and a pair \uD83D\uDE00\n".repeat(4000);
        var rope = Rope.of(TINY, text);
        var edited = rope.replace(100, 120, Rope.of("changed"));
        var expected = text.substring(0, 100) + "changed" + text.substring(120);
        var starts = lineStarts(expected);
        java.util.stream.IntStream.range(0, expected.length()).parallel().forEach(o -> {
            assertThat(edited.charAt(o)).isEqualTo(expected.charAt(o));
            assertThat(edited.lineOf(o)).isEqualTo(lineOfModel(starts, o));
        });
        assertThat(rope.toString()).isEqualTo(text);
    }

    @Example
    void aBuilderIsEmptiedByBuildAndTakesRopesAndReaders() throws IOException {
        var b = Rope.builder();
        assertThat(b.build()).isEqualTo(Rope.empty());
        var big = Rope.of("ab\n".repeat(5000));
        var r = b.append("head ").append(big).append(new StringReader("\nreader")).append(new StringBuilder(" tail")).build();
        r.check();
        assertThat(r.toString()).isEqualTo("head " + "ab\n".repeat(5000) + "\nreader tail");
        assertThat(b.build()).isEqualTo(Rope.empty());
        assertThat(Rope.read(new StringReader("x\ny"))).isEqualTo(Rope.of("x\ny"));
        assertThat(Rope.of(big)).isSameAs(big);
        assertThatThrownBy(() -> Rope.builder().append((CharSequence) null)).isInstanceOf(NullPointerException.class);
    }

    @Example
    void theRealShapeIsDeepOnMegabytesAndAnEditBuildsAPathOfNodes() {
        var rnd = new Random(7);
        var sb = new StringBuilder();
        while (sb.length() < 6_000_000) {
            sb.append("word ".repeat(rnd.nextInt(20))).append('\n');
        }
        var rope = Rope.of(sb);
        rope.check();
        assertThat(height(rope)).isGreaterThanOrEqualTo(3);
        var model = sb.toString();
        verify(rope, model, rnd, 500);
        int total = nodes(rope).size();
        var current = rope;
        for (int i = 0; i < 300; i++) {
            int at = rnd.nextInt(current.length() + 1);
            var next = switch (i % 3) {
                case 0 -> current.replace(at, at, Rope.of("typed"));
                case 1 -> current.replace(at, Math.min(current.length(), at + 1 + rnd.nextInt(5)), Rope.empty());
                default -> current.replace(at, Math.min(current.length(), at + 30), Rope.of("replacement\nwith a break"));
            };
            var made = fresh(next, current);
            assertThat(made.size()).isLessThanOrEqualTo(FRESH_PER_LEVEL * (height(next) + 2)).isLessThan(total / 100);
            assertThat(charsIn(made)).isLessThanOrEqualTo(6 * RopeTree.DEFAULT.maxLeaf);
            current = next;
        }
        current.check();
        var big = current.slice(1000, current.length() - 1000);
        big.check();
        assertThat(big.length()).isEqualTo(current.length() - 2000);
    }

    @Example
    void equalVersionsAreComparedByReadingOnlyWhatTheEditsTouched() {
        var rnd = new Random(11);
        var sb = new StringBuilder();
        while (sb.length() < 4_000_000) {
            sb.append("word ".repeat(rnd.nextInt(20))).append('\n');
        }
        var base = Rope.of(sb);
        int leaves = (int) nodes(base).stream().filter(n -> n instanceof Leaf).count();
        int worst = 0;
        for (int i = 0; i < 60; i++) {
            int at = rnd.nextInt(base.length() - 100);
            var other = switch (i % 3) {
                case 0 -> base.replace(at, at, Rope.of("typed")).replace(at, at + 5, Rope.empty());
                case 1 -> base.replace(at, at + 40, base.slice(at, at + 40));
                default -> base.slice(0, at).concat(base.slice(at, base.length()));
            };
            int[] work = new int[1];
            assertThat(RopeTree.same(base.root(), other.root(), work)).isTrue();
            assertThat(RopeTree.same(other.root(), base.root(), work)).isTrue();
            worst = Math.max(worst, work[0] / 2);
            assertThat(work[0] / 2).as("reads to compare equal versions").isLessThanOrEqualTo(4 * RopeTree.DEFAULT.maxChildren * (height(base) + 2));
        }
        assertThat(worst).as("far fewer reads than the %d chunks", leaves).isLessThan(leaves / 4);
    }

    @Example
    void aTextOfAGigaunitBuiltByDoublingSharesItsNodesAndTwoGigaunitsAreRefused() {
        var unit = "line of text\n".repeat(1000);
        var r = Rope.of(unit);
        for (int i = 0; i < 16; i++) {
            r = r.concat(r);
        }
        r.check();
        assertThat(r.length()).isEqualTo(unit.length() << 16);
        assertThat(r.lineCount()).isEqualTo(1000 * (1 << 16) + 1);
        assertThat(nodes(r).size()).isLessThan(100);
        assertThat(r.charAt(r.length() - 2)).isEqualTo('t');
        assertThat(r.lineStart(r.lineCount() - 1)).isEqualTo(r.length());
        assertThat(r.lineOf(r.length() / 2 + 7)).isEqualTo(500 * (1 << 16));
        var whole = r;
        assertThatThrownBy(() -> whole.concat(whole).concat(whole).concat(whole)).isInstanceOf(ArithmeticException.class);
    }

    @Example
    void aReaderOfSixteenMillionUnitsBuildsABalancedTreeWithoutAWholeString() throws IOException {
        int total = 16_000_000;
        var line = "a line of source text with some words in it\n";
        var reader = new Reader() {
            private int given;

            @Override
            public int read(char[] buf, int off, int len) {
                if (given >= total) {
                    return -1;
                }
                int k = Math.min(Math.min(len, 8192), total - given);
                for (int i = 0; i < k; i++) {
                    buf[off + i] = line.charAt((given + i) % line.length());
                }
                given += k;
                return k;
            }

            @Override
            public void close() {
            }
        };
        var rope = Rope.read(reader);
        rope.check();
        assertThat(rope.length()).isEqualTo(total);
        assertThat(rope.lineCount()).isEqualTo(1 + total / line.length());
        var leaves = new int[1];
        RopeTree.walk(rope.root(), n -> {
            if (n instanceof Leaf) {
                leaves[0]++;
            }
        });
        assertThat(leaves[0]).isLessThanOrEqualTo(total / RopeTree.DEFAULT.minLeaf);
        assertThat(nodes(rope).size()).isLessThan(leaves[0] * 12 / 11 + 8);
        assertThat(rope.slice(1_000_003, 1_000_050).toString()).isEqualTo(expectedSlice(line, 1_000_003, 1_000_050));
        assertThat(rope.charAt(total - 1)).isEqualTo(line.charAt((total - 1) % line.length()));
    }

    private static String expectedSlice(String line, int from, int to) {
        var sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            sb.append(line.charAt(i % line.length()));
        }
        return sb.toString();
    }
}
