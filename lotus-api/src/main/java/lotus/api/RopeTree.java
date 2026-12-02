package lotus.api;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * The persistent tree behind {@link Rope}: a B-tree whose leaves are chunks of text and whose nodes cache a
 * summary of their subtree (length, line breaks, and the {@code String.hashCode} of the content). Nothing
 * in it changes after construction, so every version is safe to read from any thread, and an edit shares
 * all the subtrees it does not touch with the version before.
 *
 * <p>Shape (checked by {@link #check}):
 * <ul>
 *   <li>all leaves are at one depth;</li>
 *   <li>a leaf holds {@link #minLeaf} to {@link #maxLeaf} code units; a branch holds
 *       {@link #minChildren} to {@link #maxChildren} children;</li>
 *   <li>the root is exempt: a lone leaf may be any size up to {@link #maxLeaf}, a root branch needs only
 *       two children;</li>
 *   <li>no chunk ends between the two halves of a surrogate pair;</li>
 *   <li>every cached summary equals the one recomputed from the children.</li>
 * </ul>
 *
 * <p>Edits are built from {@link #join} and {@link #slice}. {@code join} descends the spine of the taller
 * tree to the height of the shorter one and merges there, so it costs a node per level of difference;
 * {@code slice} cuts the two edge leaves and joins the whole subtrees between them.
 */
final class RopeTree {

    /** The shape of every tree this program makes: chunks of 512 to 2048 units, 8 to 16 children. */
    static final RopeTree DEFAULT = new RopeTree(512, 2048, 8, 16);

    /** Shortest chunk of a tree with more than one leaf. */
    final int minLeaf;
    /** Longest chunk. */
    final int maxLeaf;
    /** Chunk size the builder cuts, leaving room for typing before a leaf has to split. */
    final int fillLeaf;
    /** Fewest children of a branch that is not the root. */
    final int minChildren;
    /** Most children of a branch. */
    final int maxChildren;

    /**
     * A tree shape. A merged pair of chunks is cut in two halves, one unit off the middle at most, so
     * {@code 2 * minLeaf + 2 <= maxLeaf}; an overfull branch is cut in two halves, so
     * {@code 2 * minChildren <= maxChildren}. The builder fills chunks to {@code maxLeaf - minLeaf}.
     */
    RopeTree(int minLeaf, int maxLeaf, int minChildren, int maxChildren) {
        if (minLeaf < 1 || 2 * minLeaf + 2 > maxLeaf || minChildren < 2 || 2 * minChildren > maxChildren) {
            throw new IllegalArgumentException("not a tree shape: " + minLeaf + ".." + maxLeaf + " units, "
                    + minChildren + ".." + maxChildren + " children");
        }
        this.minLeaf = minLeaf;
        this.maxLeaf = maxLeaf;
        this.fillLeaf = maxLeaf - minLeaf;
        this.minChildren = minChildren;
        this.maxChildren = maxChildren;
    }

    static final Leaf EMPTY = new Leaf("");

    // ---------------------------------------------------------------- nodes

    /** A subtree with its summary. */
    sealed interface Node permits Leaf, Branch {
        int length();

        int lines();

        int hash();

        /** 31 to the power {@link #length()}, which lets a hash of a concatenation be combined. */
        int pow();

        /** 0 for a leaf. */
        int height();
    }

    /** A chunk of text. */
    static final class Leaf implements Node {
        final String chars;
        private final int lines;
        private final int hash;
        private final int pow;

        Leaf(String chars) {
            this.chars = chars;
            this.lines = countBreaks(chars, chars.length());
            this.hash = chars.hashCode();
            this.pow = pow31(chars.length());
        }

        @Override
        public int length() {
            return chars.length();
        }

        @Override
        public int lines() {
            return lines;
        }

        @Override
        public int hash() {
            return hash;
        }

        @Override
        public int pow() {
            return pow;
        }

        @Override
        public int height() {
            return 0;
        }
    }

    /** Children of one height, with the running totals of their lengths and line breaks. */
    static final class Branch implements Node {
        final Node[] kids;
        private final int[] endLength;
        private final int[] endLines;
        private final int height;
        private final int hash;
        private final int pow;

        /** Takes the array over: the caller never touches it again. */
        Branch(Node[] kids) {
            this.kids = kids;
            this.endLength = new int[kids.length];
            this.endLines = new int[kids.length];
            int length = 0;
            int lines = 0;
            int h = 0;
            int p = 1;
            for (int i = 0; i < kids.length; i++) {
                var k = kids[i];
                length += k.length();
                lines += k.lines();
                h = h * k.pow() + k.hash();
                p *= k.pow();
                endLength[i] = length;
                endLines[i] = lines;
            }
            this.height = kids[0].height() + 1;
            this.hash = h;
            this.pow = p;
        }

        @Override
        public int length() {
            return endLength[kids.length - 1];
        }

        @Override
        public int lines() {
            return endLines[kids.length - 1];
        }

        @Override
        public int hash() {
            return hash;
        }

        @Override
        public int pow() {
            return pow;
        }

        @Override
        public int height() {
            return height;
        }

        /** The child holding {@code offset}, which must be below {@link #length()}. */
        int childAt(int offset) {
            int c = 0;
            while (endLength[c] <= offset) {
                c++;
            }
            return c;
        }

        /** The first child whose running line breaks reach {@code breaks} (at least 1). */
        int childWithBreak(int breaks) {
            int c = 0;
            while (endLines[c] < breaks) {
                c++;
            }
            return c;
        }

        int startOf(int child) {
            return child == 0 ? 0 : endLength[child - 1];
        }

        int startLines(int child) {
            return child == 0 ? 0 : endLines[child - 1];
        }
    }

    // ---------------------------------------------------------------- reading

    static char charAt(Node root, int index) {
        var n = root;
        int i = index;
        while (n instanceof Branch b) {
            int c = b.childAt(i);
            i -= b.startOf(c);
            n = b.kids[c];
        }
        return ((Leaf) n).chars.charAt(i);
    }

    static char firstChar(Node root) {
        var n = root;
        while (n instanceof Branch b) {
            n = b.kids[0];
        }
        return ((Leaf) n).chars.charAt(0);
    }

    static char lastChar(Node root) {
        var n = root;
        while (n instanceof Branch b) {
            n = b.kids[b.kids.length - 1];
        }
        var s = ((Leaf) n).chars;
        return s.charAt(s.length() - 1);
    }

    static Leaf firstLeaf(Node root) {
        var n = root;
        while (n instanceof Branch b) {
            n = b.kids[0];
        }
        return (Leaf) n;
    }

    static Leaf lastLeaf(Node root) {
        var n = root;
        while (n instanceof Branch b) {
            n = b.kids[b.kids.length - 1];
        }
        return (Leaf) n;
    }

    /** The number of {@code '\n'} before {@code offset}, which is the line it is on. */
    static int lineOf(Node root, int offset) {
        var n = root;
        int o = offset;
        int line = 0;
        while (n instanceof Branch b) {
            int c = o < b.length() ? b.childAt(o) : b.kids.length - 1;
            line += b.startLines(c);
            o -= b.startOf(c);
            n = b.kids[c];
        }
        return line + countBreaks(((Leaf) n).chars, o);
    }

    /** Where the {@code line}th line starts, for {@code 1 <= line <= root.lines()}. */
    static int lineStart(Node root, int line) {
        var n = root;
        int breaks = line;
        int offset = 0;
        while (n instanceof Branch b) {
            int c = b.childWithBreak(breaks);
            breaks -= b.startLines(c);
            offset += b.startOf(c);
            n = b.kids[c];
        }
        var s = ((Leaf) n).chars;
        int at = -1;
        for (int i = 0; i < breaks; i++) {
            at = s.indexOf('\n', at + 1);
        }
        return offset + at + 1;
    }

    static void appendTo(Node n, StringBuilder out) {
        if (n instanceof Leaf l) {
            out.append(l.chars);
        } else {
            for (var k : ((Branch) n).kids) {
                appendTo(k, out);
            }
        }
    }

    /** Feeds every chunk of {@code n}, in order, to {@code out}. */
    static void appendChunks(Node n, Builder out) {
        if (n instanceof Leaf l) {
            out.append(l.chars);
        } else {
            for (var k : ((Branch) n).kids) {
                appendChunks(k, out);
            }
        }
    }

    // ---------------------------------------------------------------- equality

    /**
     * Same text. Equal hashes and lengths are checked first; subtrees shared by identity at the start and
     * the end of two parallel branches are skipped, so two versions of one text compare in about the time
     * of what changed.
     */
    static boolean same(Node a, Node b) {
        if (a == b) {
            return true;
        }
        if (a.length() != b.length() || a.hash() != b.hash() || a.lines() != b.lines()) {
            return false;
        }
        if (a instanceof Branch x && b instanceof Branch y && x.height == y.height) {
            int kx = x.kids.length;
            int ky = y.kids.length;
            int m = Math.min(kx, ky);
            int p = 0;
            while (p < m && x.kids[p] == y.kids[p]) {
                p++;
            }
            int s = 0;
            while (s < m - p && x.kids[kx - 1 - s] == y.kids[ky - 1 - s]) {
                s++;
            }
            if (kx - p - s == 1 && ky - p - s == 1) {
                return same(x.kids[p], y.kids[p]);
            }
            return sameChunks(new Chunks(x.kids, p, kx - s), new Chunks(y.kids, p, ky - s));
        }
        return sameChunks(new Chunks(new Node[] {a}, 0, 1), new Chunks(new Node[] {b}, 0, 1));
    }

    private static boolean sameChunks(Chunks a, Chunks b) {
        var sa = a.next();
        var sb = b.next();
        int ia = 0;
        int ib = 0;
        while (sa != null && sb != null) {
            int k = Math.min(sa.length() - ia, sb.length() - ib);
            if (!sa.regionMatches(ia, sb, ib, k)) {
                return false;
            }
            ia += k;
            ib += k;
            if (ia == sa.length()) {
                sa = a.next();
                ia = 0;
            }
            if (ib == sb.length()) {
                sb = b.next();
                ib = 0;
            }
        }
        return sa == null && sb == null;
    }

    /** The chunk strings of a run of sibling subtrees, in order. */
    private static final class Chunks {
        private final Node[][] kids;
        private final int[] at;
        private final int[] to;
        private int depth;

        Chunks(Node[] run, int from, int toExclusive) {
            int h = run.length == 0 ? 0 : run[from < toExclusive ? from : 0].height() + 1;
            kids = new Node[h + 1][];
            at = new int[h + 1];
            to = new int[h + 1];
            kids[0] = run;
            at[0] = from;
            to[0] = toExclusive;
            depth = 0;
        }

        String next() {
            while (depth >= 0) {
                if (at[depth] >= to[depth]) {
                    depth--;
                    continue;
                }
                var n = kids[depth][at[depth]++];
                if (n instanceof Leaf l) {
                    return l.chars;
                }
                var b = (Branch) n;
                depth++;
                kids[depth] = b.kids;
                at[depth] = 0;
                to[depth] = b.kids.length;
            }
            return null;
        }
    }

    // ---------------------------------------------------------------- slice and join

    /** {@code [from, to)} of {@code n}, sharing the subtrees inside the range. */
    Node slice(Node n, int from, int to) {
        if (from == to) {
            return EMPTY;
        }
        if (from == 0 && to == n.length()) {
            return n;
        }
        if (n instanceof Leaf l) {
            return new Leaf(l.chars.substring(from, to));
        }
        var b = (Branch) n;
        int i = b.childAt(from);
        int j = b.childAt(to - 1);
        if (i == j) {
            int start = b.startOf(i);
            return slice(b.kids[i], from - start, to - start);
        }
        var left = slice(b.kids[i], from - b.startOf(i), b.kids[i].length());
        var right = slice(b.kids[j], 0, to - b.startOf(j));
        if (i + 1 == j) {
            return join(left, right);
        }
        var middle = j - i - 2 == 0 ? b.kids[i + 1] : new Branch(Arrays.copyOfRange(b.kids, i + 1, j));
        return join(join(left, middle), right);
    }

    /**
     * {@code a} followed by {@code b}. Neither may split a surrogate pair at the join; the caller checks.
     * Either may be a root exempt from the minimum sizes; the result is a valid root.
     */
    Node join(Node a, Node b) {
        if (a.length() == 0) {
            return b;
        }
        if (b.length() == 0) {
            return a;
        }
        int ha = a.height();
        int hb = b.height();
        if (ha < hb) {
            var kb = ((Branch) b).kids;
            if (ha == hb - 1 && isFull(a)) {
                return group(cat(new Node[] {a}, 0, 1, kb, 0, kb.length));
            }
            var n = join(a, kb[0]);
            var head = children(n, hb - 1);
            return group(cat(head, 0, head.length, kb, 1, kb.length));
        }
        if (ha > hb) {
            var ka = ((Branch) a).kids;
            int last = ka.length - 1;
            if (hb == ha - 1 && isFull(b)) {
                return group(cat(ka, 0, ka.length, new Node[] {b}, 0, 1));
            }
            var n = join(ka[last], b);
            var tail = children(n, ha - 1);
            return group(cat(ka, 0, last, tail, 0, tail.length));
        }
        if (isFull(a) && isFull(b)) {
            return new Branch(new Node[] {a, b});
        }
        if (ha == 0) {
            return mergeLeaves((Leaf) a, (Leaf) b);
        }
        var ka = ((Branch) a).kids;
        var kb = ((Branch) b).kids;
        return group(cat(ka, 0, ka.length, kb, 0, kb.length));
    }

    /** Whether the node meets the minimum of a node that is not the root. */
    private boolean isFull(Node n) {
        return n instanceof Leaf l ? l.length() >= minLeaf : ((Branch) n).kids.length >= minChildren;
    }

    /** A join result of {@code height} as a list of nodes of that height: itself, or its two halves. */
    private static Node[] children(Node n, int height) {
        return n.height() == height ? new Node[] {n} : ((Branch) n).kids;
    }

    /**
     * One node over {@code kids}, or two halves under a new node when there are more than
     * {@link #maxChildren}; each half then has at least {@link #minChildren}.
     */
    private Node group(Node[] kids) {
        if (kids.length <= maxChildren) {
            return new Branch(kids);
        }
        int half = kids.length / 2;
        return new Branch(new Node[] {
                new Branch(Arrays.copyOfRange(kids, 0, half)),
                new Branch(Arrays.copyOfRange(kids, half, kids.length))});
    }

    private static Node[] cat(Node[] x, int xFrom, int xTo, Node[] y, int yFrom, int yTo) {
        var out = new Node[xTo - xFrom + yTo - yFrom];
        System.arraycopy(x, xFrom, out, 0, xTo - xFrom);
        System.arraycopy(y, yFrom, out, xTo - xFrom, yTo - yFrom);
        return out;
    }

    /**
     * Two neighbouring chunks, one of them short: one chunk if they fit, else two near equal halves. The
     * seam between them is an old one and never splits a pair, so a cut moved by one unit is safe, and the
     * seam itself is always a cut that fits.
     */
    private Node mergeLeaves(Leaf a, Leaf b) {
        var s = a.chars.concat(b.chars);
        int n = s.length();
        if (n <= maxLeaf) {
            return new Leaf(s);
        }
        int cut = n / 2;
        if (splitsPair(s, cut)) {
            if (cut + 1 <= maxLeaf) {
                cut++;
            } else if (n - (cut - 1) <= maxLeaf) {
                cut--;
            } else {
                cut = a.length();
            }
        }
        return new Branch(new Node[] {new Leaf(s.substring(0, cut)), new Leaf(s.substring(cut))});
    }

    static boolean splitsPair(CharSequence s, int cut) {
        return cut > 0 && cut < s.length()
                && Character.isHighSurrogate(s.charAt(cut - 1)) && Character.isLowSurrogate(s.charAt(cut));
    }

    /**
     * {@code a} followed by {@code b}, for any two texts: when the join would split a surrogate pair, the
     * two edge chunks are cut again around the seam.
     */
    Node concat(Node a, Node b) {
        if (a.length() == 0) {
            return b;
        }
        if (b.length() == 0) {
            return a;
        }
        if (!Character.isHighSurrogate(lastChar(a)) || !Character.isLowSurrogate(firstChar(b))) {
            return join(a, b);
        }
        var la = lastLeaf(a);
        var fb = firstLeaf(b);
        var left = slice(a, 0, a.length() - la.length());
        var right = slice(b, fb.length(), b.length());
        var bridge = new Builder().append(la.chars).append(fb.chars).build();
        return join(join(left, bridge), right);
    }

    // ---------------------------------------------------------------- building

    /**
     * Collects text in order and cuts it into chunks of {@link #fillLeaf}, then builds the tree from the
     * bottom, so a text of {@code n} units costs O(n) and one copy, whatever the pieces it arrives in.
     * Not thread-safe; {@link #build} empties it for reuse.
     */
    Builder builder() {
        return new Builder();
    }

    final class Builder {
        private final List<Node> leaves = new ArrayList<>();
        private final char[] buffer = new char[maxLeaf];
        private int filled;

        Builder append(String s) {
            int n = s.length();
            int i = 0;
            while (i < n) {
                if (filled == 0) {
                    while (n - i >= maxLeaf) {
                        int cut = cutAt(s, i);
                        leaves.add(new Leaf(s.substring(i, i + cut)));
                        i += cut;
                    }
                    if (i == n) {
                        break;
                    }
                }
                int k = Math.min(maxLeaf - filled, n - i);
                s.getChars(i, i + k, buffer, filled);
                filled += k;
                i += k;
                if (filled == maxLeaf) {
                    flush();
                }
            }
            return this;
        }

        Builder append(CharSequence chars) {
            if (chars instanceof String s) {
                return append(s);
            }
            int n = chars.length();
            for (int i = 0; i < n; i++) {
                buffer[filled++] = chars.charAt(i);
                if (filled == maxLeaf) {
                    flush();
                }
            }
            return this;
        }

        Builder read(Reader reader) throws IOException {
            while (true) {
                int k = reader.read(buffer, filled, maxLeaf - filled);
                if (k < 0) {
                    return this;
                }
                filled += k;
                if (filled == maxLeaf) {
                    flush();
                }
            }
        }

        /** The size of the next chunk of {@code s} starting at {@code from}: {@link #fillLeaf}, or one less. */
        private int cutAt(String s, int from) {
            return Character.isHighSurrogate(s.charAt(from + fillLeaf - 1)) ? fillLeaf - 1 : fillLeaf;
        }

        private void flush() {
            int cut = Character.isHighSurrogate(buffer[fillLeaf - 1]) ? fillLeaf - 1 : fillLeaf;
            leaves.add(new Leaf(new String(buffer, 0, cut)));
            System.arraycopy(buffer, cut, buffer, 0, filled - cut);
            filled -= cut;
        }

        Node build() {
            Node root;
            if (leaves.isEmpty()) {
                root = filled == 0 ? EMPTY : new Leaf(new String(buffer, 0, filled));
            } else {
                leaves.add(new Leaf(new String(buffer, 0, filled)));
                root = assemble(leaves.toArray(new Node[0]));
            }
            leaves.clear();
            filled = 0;
            return root;
        }
    }

    /** A balanced tree over valid leaves, each level cut into near equal groups. */
    private Node assemble(Node[] level) {
        while (level.length > 1) {
            int groups = (level.length + maxChildren - 1) / maxChildren;
            var up = new Node[groups];
            int at = 0;
            for (int g = 0; g < groups; g++) {
                int size = level.length / groups + (g < level.length % groups ? 1 : 0);
                up[g] = new Branch(Arrays.copyOfRange(level, at, at + size));
                at += size;
            }
            level = up;
        }
        return level[0];
    }

    // ---------------------------------------------------------------- invariants

    /**
     * Throws {@link IllegalStateException} naming the first broken invariant: sizes within bounds except at
     * the root, one depth for all leaves, summaries equal to their recomputation, no chunk ending inside a
     * surrogate pair.
     */
    void check(Node root) {
        if (root instanceof Leaf l) {
            require(l.length() <= maxLeaf, "root leaf longer than maxLeaf: " + l.length());
        } else {
            require(((Branch) root).kids.length >= 2, "root branch with fewer than two children");
        }
        checkNode(root, true);
        var chunks = new Chunks(new Node[] {root}, 0, 1);
        String previous = null;
        for (var s = chunks.next(); s != null; s = chunks.next()) {
            if (previous != null) {
                require(!(Character.isHighSurrogate(previous.charAt(previous.length() - 1))
                        && Character.isLowSurrogate(s.charAt(0))), "a chunk ends inside a surrogate pair");
            }
            previous = s;
        }
    }

    private void checkNode(Node n, boolean root) {
        if (n instanceof Leaf l) {
            require(l.length() <= maxLeaf, "leaf longer than maxLeaf: " + l.length());
            require(root || l.length() >= minLeaf, "leaf shorter than minLeaf: " + l.length());
            require(root || l.length() > 0, "empty leaf");
            require(l.lines() == (int) l.chars.chars().filter(c -> c == '\n').count(), "leaf line count");
            require(l.hash() == l.chars.hashCode(), "leaf hash");
            int p = 1;
            for (int i = 0; i < l.length(); i++) {
                p *= 31;
            }
            require(l.pow() == p, "leaf pow");
            return;
        }
        var b = (Branch) n;
        int count = b.kids.length;
        require(count <= maxChildren, "branch with more than maxChildren children: " + count);
        require(root || count >= minChildren, "branch with fewer than minChildren children: " + count);
        int length = 0;
        int lines = 0;
        int hash = 0;
        int pow = 1;
        for (int i = 0; i < count; i++) {
            var k = b.kids[i];
            require(k.height() == b.height() - 1, "leaves at different depths");
            checkNode(k, false);
            length += k.length();
            lines += k.lines();
            hash = hash * k.pow() + k.hash();
            pow *= k.pow();
            require(b.endLength[i] == length, "running length");
            require(b.endLines[i] == lines, "running line breaks");
        }
        require(b.hash() == hash, "branch hash");
        require(b.pow() == pow, "branch pow");
    }

    private static void require(boolean ok, String what) {
        if (!ok) {
            throw new IllegalStateException("rope invariant broken: " + what);
        }
    }

    // ---------------------------------------------------------------- helpers

    static int countBreaks(String s, int end) {
        int n = 0;
        for (int i = s.indexOf('\n'); i >= 0 && i < end; i = s.indexOf('\n', i + 1)) {
            n++;
        }
        return n;
    }

    private static int pow31(int n) {
        int r = 1;
        int base = 31;
        for (int e = n; e > 0; e >>>= 1) {
            if ((e & 1) != 0) {
                r *= base;
            }
            base *= base;
        }
        return r;
    }

    /** Every node reachable from {@code root}, itself included, in pre-order. */
    static void walk(Node root, Consumer<Node> visit) {
        visit.accept(root);
        if (root instanceof Branch b) {
            for (var k : b.kids) {
                walk(k, visit);
            }
        }
    }
}
