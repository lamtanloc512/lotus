package lotus.syntax;

import io.github.treesitter.jtreesitter.Node;
import io.github.treesitter.jtreesitter.Tree;
import java.lang.ref.Cleaner;
import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import lotus.api.FoldRanges;
import lotus.api.Rope;
import lotus.api.TextRange;

/**
 * One version of a text read by Tree-sitter: the text and its syntax tree. Value type: nothing
 * changes it, every question about it gives the same answer, and it may be read from any thread. An
 * edit gives a new one ({@link #next}), which shares with this every node the edit left alone.
 *
 * <p>The tree lives in native memory and is freed when this value is no longer reachable (a {@link
 * Cleaner}), so a model may hold it as it holds a string. A superseded version keeps only the nodes
 * it does not share with the next one (25 to 340 KB in the measurements of ADR 0122); when more
 * than {@link #BOUND} trees beyond the last count are held, a collection is asked for.
 *
 * <p>Laws ({@code SyntaxTreeLawsTest}): reaching a text by {@link #next} from any earlier text,
 * then {@link #settled}, gives the tree ({@link #shape}) and the {@link #spans} of reading it
 * whole; a line's spans are the same in any window that holds it; {@link #around} grows strictly
 * outward and ends at the whole text.
 */
public final class SyntaxTree {

  private static final Cleaner CLEANER = Cleaner.create();
  private static final AtomicLong LIVE = new AtomicLong();

  /**
   * How many trees may be held before a collection is asked for: native memory does not press the
   * Java heap, so a run of keystrokes in a quiet heap would hold every superseded version until the
   * next collection.
   */
  static final long BOUND = 256;

  private static final AtomicLong ASKED_AT = new AtomicLong(BOUND);

  private final Reader reader;
  private final Rope text;
  private final Tree tree;

  SyntaxTree(Reader reader, Rope text, Tree tree) {
    this.reader = Objects.requireNonNull(reader, "reader");
    this.text = Objects.requireNonNull(text, "text");
    this.tree = tree;
    long live = LIVE.incrementAndGet();
    CLEANER.register(this, new Free(tree));
    long asked = ASKED_AT.get();
    if (live > asked && ASKED_AT.compareAndSet(asked, live + BOUND)) {
      Thread.startVirtualThread(System::gc);
    }
  }

  /** Frees a tree; holds nothing of the value it frees for. */
  private record Free(Tree tree) implements Runnable {
    @Override
    public void run() {
      tree.close();
      long live = LIVE.decrementAndGet();
      ASKED_AT.updateAndGet(a -> Math.max(BOUND, Math.min(a, live + BOUND)));
    }
  }

  /** How many trees are held in native memory now: for benchmarks and tests. */
  public static long live() {
    return LIVE.get();
  }

  /**
   * A styled span of one line, in UTF-16 units from the line's start.
   *
   * @param start where it starts
   * @param end where it ends
   * @param scope its TextMate scope
   */
  public record Span(int start, int end, String scope) {
    public Span {
      Objects.requireNonNull(scope, "scope");
      if (start < 0 || end <= start) {
        throw new IllegalArgumentException("bad span " + start + ".." + end);
      }
    }
  }

  /** The text this is the tree of. */
  public Rope text() {
    return text;
  }

  /** The grammar it was read with. */
  public Grammar grammar() {
    return reader.grammar();
  }

  /**
   * {@code after}, an edit of {@link #text()}, read from this tree: the parser reads again only
   * what the edit touched. This one stays as it was.
   */
  public SyntaxTree next(Rope after) {
    if (after == text) {
      return this;
    }
    try {
      var edited = tree.clone();
      try {
        edited.edit(Reader.edit(text, after));
        return new SyntaxTree(reader, after, reader.parse(after, edited));
      } finally {
        edited.close();
      }
    } finally {
      Reference.reachabilityFence(this);
    }
  }

  /**
   * This tree, or the text read whole when this one has an error. Tree-sitter recovers from an
   * error by what it can reuse, so a tree reached by {@link #next} through broken text may hold
   * another recovery than a fresh read; a tree without an error is the tree a fresh read gives.
   * Called when the text rests.
   */
  public SyntaxTree settled() {
    return hasError() ? reader.read(text) : this;
  }

  /** Each line's spans, for lines {@code first..last} of {@link #text()}. */
  public List<List<Span>> spans(int first, int last) {
    int lines = text.lineCount();
    if (first > last || first < 0 || last >= lines) {
      throw new IndexOutOfBoundsException("lines " + first + ".." + last + " of " + lines);
    }
    var starts = new int[last - first + 1];
    var ends = new int[starts.length];
    for (int l = first; l <= last; l++) {
      starts[l - first] = text.lineStart(l);
      ends[l - first] = text.lineEnd(l);
    }
    try {
      var captures = reader.captures(tree, text, starts[0], ends[ends.length - 1]);
      return Painter.paint(starts, ends, captures);
    } finally {
      Reference.reachabilityFence(this);
    }
  }

  /**
   * Where the lines fold: a node of one of the grammar's folding types that spans lines, from its
   * first line through its last, or through the line before when that line holds only the node's
   * closing bracket.
   */
  public FoldRanges folds() {
    List<int[]> nodes;
    try {
      nodes = reader.foldNodes(tree);
    } finally {
      Reference.reachabilityFence(this);
    }
    var out = new ArrayList<FoldRanges.Range>(nodes.size());
    for (var n : nodes) {
      int last = closerAlone(n[1], n[2]) ? n[1] - 1 : n[1];
      if (last > n[0]) {
        out.add(new FoldRanges.Range(n[0], last));
      }
    }
    return FoldRanges.of(out);
  }

  /** Whether line {@code line} holds nothing before column {@code end} but one closing bracket. */
  private boolean closerAlone(int line, int end) {
    int start = text.lineStart(line);
    int at = start + end - 1;
    if (end <= 0 || "}])".indexOf(text.charAt(at)) < 0) {
      return false;
    }
    for (int i = start; i < at; i++) {
      if (!Character.isWhitespace(text.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  /**
   * The ranges around {@code at}, from the smallest named node holding it out to the whole text,
   * each strictly larger than the one before: what Expand Selection grows through.
   */
  public List<TextRange> around(int at) {
    int i = Math.clamp(at, 0, text.length());
    var out = new ArrayList<TextRange>();
    try {
      var node = tree.getRootNode().getNamedDescendant(2 * i, 2 * i);
      while (node.isPresent()) {
        var n = node.get();
        var r = new TextRange(n.getStartByte() / 2, n.getEndByte() / 2);
        boolean holds = r.start() <= i && i <= r.end();
        if (holds && (out.isEmpty() || r.length() > out.getLast().length())) {
          out.add(r);
        }
        node = n.getParent();
      }
    } finally {
      Reference.reachabilityFence(this);
    }
    if (out.isEmpty() || out.getLast().length() < text.length()) {
      out.add(new TextRange(0, text.length()));
    }
    return List.copyOf(out);
  }

  /** Whether the parser had to recover from text the grammar does not read. */
  public boolean hasError() {
    try {
      return tree.getRootNode().hasError();
    } finally {
      Reference.reachabilityFence(this);
    }
  }

  /**
   * Every node in order, with its type, its range and whether it is missing: two trees of one text
   * with the same shape are the same tree. For laws.
   */
  String shape() {
    var out = new StringBuilder();
    try {
      shape(tree.getRootNode(), out);
    } finally {
      Reference.reachabilityFence(this);
    }
    return out.toString();
  }

  private static void shape(Node n, StringBuilder out) {
    out.append(n.getType())
        .append(n.isMissing() ? "!" : "")
        .append('@')
        .append(n.getStartByte() / 2)
        .append('-')
        .append(n.getEndByte() / 2)
        .append(' ');
    for (var c : n.getChildren()) {
      shape(c, out);
    }
  }
}
