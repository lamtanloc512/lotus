package lotus.core;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import lotus.api.Key;
import lotus.api.Node;

/**
 * What the windowed columns ({@link lotus.api.Style#windowed}) of a tree are laid out for: how far
 * each scrolling box is scrolled on screen, as the runtime keeps it ({@link Interaction#windows}).
 * A scrolling box missing from it shows its start, or its end when it is anchored there.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param offsets by scrolling box, how far its content is moved up
 */
public record Windows(Map<NodeId, Float> offsets) {

  /** No scrolling box has moved: each shows its anchor. */
  public static final Windows NONE = new Windows(Map.of());

  public Windows {
    offsets = Map.copyOf(offsets);
  }

  /**
   * The rows a lazy column ({@link lotus.api.Style#lazy}) placed, in order: each one's key, its
   * place in the split's items, and its top and bottom in its scrolling box's content (0 is the
   * content's top at offset 0); and {@code origin}, where the split's first row starts there.
   */
  public record Rows(Key[] keys, int[] index, float[] tops, float[] bottoms, float origin) {

    /**
     * The place among these rows of the one keyed {@code key}, trying {@code hint} first; or -1.
     */
    int find(Key key, int hint) {
      for (int i = 0; i < keys.length; i++) {
        if (index[i] == hint && keys[i].equals(key)) {
          return i;
        }
      }
      for (int i = 0; i < keys.length; i++) {
        if (keys[i].equals(key)) {
          return i;
        }
      }
      return -1;
    }
  }

  /**
   * What a scrolling box holds still while a lazy column in it learns its rows' heights: a row, by
   * key and its place among the items when it was chosen, and its top in the box's content then.
   * When a later layout puts that row elsewhere, because rows above it were measured taller or
   * shorter than their estimate, the runtime moves the box's offset by as much, so the row stays
   * where it was on screen ({@link Interaction}).
   */
  public record Anchor(Key key, int index, float top) {
    public Anchor {
      Objects.requireNonNull(key, "key");
    }
  }

  /**
   * A windowed column as laid out: which of its children have boxes ({@code first} to {@code last};
   * none when {@code last < first}), and the offsets of its scrolling box for which no child
   * without a box shows ({@code from} to {@code to}, unbounded at an end whose children all have
   * boxes). For a lazy column, the rows it placed and what it remembers of the rest.
   *
   * <p>Value type, but for the index of its keys built the first time one is looked up.
   */
  public static final class Placed {

    private final NodeId scroller;
    private final NodeId column;
    private final Node.Box<?> box;
    private final int first;
    private final int last;
    private final float from;
    private final float to;
    private final boolean endAnchored;
    private final float max;
    private volatile Map<Object, Integer> keys;

    /** For a lazy column: its rows, its split now, its items now and the rows it placed. */
    private final LazyRows<?> rows;

    private final Node.Split<?> split;
    private final List<?> items;
    private final int splitAt;
    private final Rows placed;

    Placed(
        NodeId scroller,
        NodeId column,
        Node.Box<?> box,
        int first,
        int last,
        float from,
        float to,
        boolean endAnchored,
        float max) {
      this.scroller = Objects.requireNonNull(scroller, "scroller");
      this.column = Objects.requireNonNull(column, "column");
      this.box = Objects.requireNonNull(box, "box");
      this.first = first;
      this.last = last;
      this.from = from;
      this.to = to;
      this.endAnchored = endAnchored;
      this.max = max;
      this.rows = null;
      this.split = null;
      this.items = null;
      this.splitAt = -1;
      this.placed = null;
    }

    private Placed(
        NodeId scroller,
        NodeId column,
        Node.Box<?> box,
        int splitAt,
        float from,
        float to,
        boolean endAnchored,
        float max,
        LazyRows<?> rows,
        Node.Split<?> split,
        Rows placed) {
      this.scroller = Objects.requireNonNull(scroller, "scroller");
      this.column = Objects.requireNonNull(column, "column");
      this.box = Objects.requireNonNull(box, "box");
      this.first = 0;
      this.last = -1;
      this.from = from;
      this.to = to;
      this.endAnchored = endAnchored;
      this.max = max;
      this.rows = rows;
      this.split = split;
      this.items = rows.items();
      this.splitAt = splitAt;
      this.placed = placed;
    }

    /** A lazy column as laid out ({@link lotus.api.Style#lazy}). */
    static Placed lazy(
        NodeId scroller,
        NodeId column,
        Node.Box<?> box,
        int splitAt,
        float from,
        float to,
        boolean endAnchored,
        float max,
        LazyRows<?> rows,
        Node.Split<?> split,
        Rows placed) {
      return new Placed(
          scroller, column, box, splitAt, from, to, endAnchored, max, rows, split, placed);
    }

    /** Whether the column is lazy: its split's rows are drawn only near the view. */
    public boolean lazy() {
      return rows != null;
    }

    /** The rows a lazy column placed; none for a windowed one. */
    public Rows rows() {
      return placed == null
          ? new Rows(new Key[0], new int[0], new float[0], new float[0], 0)
          : placed;
    }

    /**
     * The row a lazy column placed at {@code offset} in its scrolling box's content, the first
     * whose bottom is below it, as an anchor: when {@code offset} falls in the gap above it, only
     * if the row above it was placed too (or it is the first row), so no row of unknown height lies
     * between; empty when none placed is there.
     */
    public Optional<Anchor> anchorAt(float offset) {
      if (placed == null) {
        return Optional.empty();
      }
      var index = placed.index();
      for (int i = 0; i < placed.keys().length; i++) {
        if (placed.bottoms()[i] > offset) {
          boolean next = i == 0 ? index[0] == 0 : index[i - 1] == index[i] - 1;
          return placed.tops()[i] <= offset + 1 || next
              ? Optional.of(new Anchor(placed.keys()[i], index[i], placed.tops()[i]))
              : Optional.empty();
        }
      }
      return Optional.empty();
    }

    /**
     * Where {@code anchor}'s row stands in this layout: where it was placed, else where the heights
     * above it, measured or estimated, put it; empty when the column holds no such row.
     */
    public OptionalDouble top(Anchor anchor) {
      if (placed == null) {
        return OptionalDouble.empty();
      }
      int i = placed.find(anchor.key(), anchor.index());
      if (i >= 0) {
        return OptionalDouble.of(placed.tops()[i]);
      }
      int j = rowIndex(anchor.key());
      return j < 0 ? OptionalDouble.empty() : OptionalDouble.of(placed.origin() + rows.top(j));
    }

    @SuppressWarnings("unchecked") // the memo and the split were made for the same messages
    private <M> int rowIndex(Key key) {
      var memo = (LazyRows<M>) rows;
      return memo.items() != items ? -1 : memo.indexOf(key, (Node.Split<M>) split);
    }

    /** The scrolling box the column shows in. */
    public NodeId scroller() {
      return scroller;
    }

    /** The column. */
    public NodeId column() {
      return column;
    }

    /** How many children the column has, with a box or not. */
    public int count() {
      return rows == null ? box.children().size() : box.children().size() - 1 + items.size();
    }

    /** The index of the column's child keyed {@code key}, or -1. */
    public int indexOf(Object key) {
      if (rows != null) {
        return lazyIndexOf(key);
      }
      var known = keys;
      if (known == null) {
        var made = new HashMap<Object, Integer>();
        var children = box.children();
        for (int i = 0; i < children.size(); i++) {
          if (children.get(i) instanceof Node.Keyed<?> k) {
            made.put(k.key(), i);
          }
        }
        known = made;
        keys = known;
      }
      return known.getOrDefault(key, -1);
    }

    /** Whether the column has a child keyed {@code key} but gave it no box. */
    public boolean holds(Object key) {
      if (rows != null) {
        return key instanceof Key k
            && placed.find(k, -1) < 0
            && staticIndex(k) < 0
            && held(rows, k);
      }
      int i = indexOf(key);
      return i >= 0 && (i < first || i > last);
    }

    @SuppressWarnings("unchecked") // the memo and the split were made for the same messages
    private <M> boolean held(LazyRows<M> memo, Key key) {
      return memo.held(items, key, (Node.Split<M>) split);
    }

    @SuppressWarnings("unchecked") // the memo and the split were made for the same messages
    private <M> int lazyIndexOf(Object key) {
      if (!(key instanceof Key k)) {
        return -1;
      }
      int at = staticIndex(k);
      if (at >= 0) {
        return at;
      }
      int i = placed.find(k, -1);
      if (i >= 0) {
        return splitAt + placed.index()[i];
      }
      var memo = (LazyRows<M>) rows;
      if (memo.items() != items) {
        return -1;
      }
      int j = memo.indexOf(k, (Node.Split<M>) split);
      return j < 0 ? -1 : splitAt + j;
    }

    /** The index among the drawn children of the lazy column's other child keyed {@code key}. */
    private int staticIndex(Key key) {
      var children = box.children();
      for (int i = 0; i < children.size(); i++) {
        if (children.get(i) instanceof Node.Keyed<?> k && k.key().equals(key)) {
          return i < splitAt ? i : i - 1 + items.size();
        }
      }
      return -1;
    }

    /** Whether every child its scrolling box shows for {@code windows} has a box. */
    public boolean covers(Windows windows) {
      float at = offset(windows.offsets().get(scroller), endAnchored, max);
      return at >= from - EPSILON && at <= to + EPSILON;
    }

    private static final float EPSILON = 0.5f;
  }

  /**
   * The offset a scrolling box that can scroll {@code max} shows for {@code at}: its anchor when it
   * never moved.
   */
  static float offset(Float at, boolean endAnchored, float max) {
    return at == null ? (endAnchored ? max : 0) : Math.clamp(at, 0, max);
  }
}
