package lotus.core;

import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lotus.api.Key;
import lotus.api.Node;

/**
 * What a lazy column ({@link lotus.api.Style#lazy}) remembers of its split's rows from one layout
 * to the next: each row's height, measured when it was last drawn or else the mean of the rows
 * measured, their running sums, each row's natural width at the width the column is offered and the
 * widest of them, the rows drawn by key, and the keys by index once one is asked for. Positions are
 * sums of heights and gaps, so finding the row at an offset or the top of a row costs a logarithm
 * of the row count, and a frame touches only the rows it draws.
 *
 * <p>A memo, not a value: the layouts of one column hand it on and add to it, and what it holds is
 * a fact about a drawn item (its node, its height at a width), checked by the item's identity, the
 * split's context and the row's place at the end before it is used. Only the heights of rows not
 * drawn since their item changed are estimates. A list that is another instance is compared with
 * the last item by item, by identity: the one cost per frame that grows with the list, a reference
 * comparison per item and no allocation.
 *
 * <p>UI thread only.
 */
final class LazyRows<M> {

  /** The height of a row before any row of the column was measured. */
  static final float FIRST_ESTIMATE = 32;

  /** The most heights remembered by item, so a row that moves keeps its height. */
  private static final int REMEMBERED = 65_536;

  /** How many changed places a sync remembers, so the list before it can still be asked about. */
  private static final int CHANGES = 32;

  /** A drawn row: the item, whether it was the last, and the keyed node drawn. */
  private record Drawn<M>(Object item, boolean last, Node.Keyed<M> child) {}

  private List<?> items = List.of();
  private int n;
  private Object context;

  /** The list before the last sync that changed it, and the places that sync changed. */
  private List<?> before = List.of();

  private int beforeCount;
  private final int[] changed = new int[CHANGES];
  private int changes = -1; // -1: more than CHANGES, or none recorded

  private int capacity;
  private float[] heights = new float[0];
  private boolean[] known = new boolean[0];
  private Key[] keys = new Key[0];
  private double[] sums = new double[1]; // Fenwick tree of the known heights, from 1
  private int[] unknowns = new int[1]; // Fenwick tree of the rows with no height yet, from 1
  private double knownSum;
  private int knownCount;
  private float gap;

  private HashMap<Key, Integer> index; // null until asked for
  private List<?> freshFor; // the list the index was last built from with the split's key now

  private float[] widths = new float[0]; // each row's natural width at the offered one, NaN unknown
  private final TreeMap<Float, Integer> naturals = new TreeMap<>(); // the known widths, counted
  private float offered = Float.NaN;
  private Optional<Object> revealed = Optional.empty();

  private final IdentityHashMap<Object, Float> byItem = new IdentityHashMap<>();
  private float width = -1;
  private final HashMap<Key, Drawn<M>> drawn = new HashMap<>();

  /** The rows of the split now: a reference per item. */
  List<?> items() {
    return items;
  }

  int size() {
    return n;
  }

  /**
   * Brings the memo up to {@code split}'s items and context, and the gap between rows: a list that
   * is the same instance costs nothing; another is compared with the last place by place, by
   * identity, and only the places that differ are looked at.
   */
  void sync(Node.Split<M> split, float gap) {
    this.gap = gap;
    if (!Objects.equals(split.context(), context)) {
      context = split.context();
      drawn.clear();
      byItem.clear();
    }
    var list = split.items();
    if (list == items) {
      return;
    }
    int m = list.size();
    int common = Math.min(n, m);
    before = items;
    beforeCount = n;
    changes = 0;
    grow(m);
    var old = items;
    for (int j = 0; j < common; j++) {
      var item = list.get(j);
      if (item != old.get(j)) {
        replaced(j, item, split);
      }
    }
    for (int j = n - 1; j >= m; j--) {
      note(j);
      removed(j);
    }
    items = list;
    for (int j = n; j < m; j++) {
      appended(j, list.get(j), split);
    }
    n = m;
  }

  /** The width the rows are drawn at: another one makes every height an estimate to measure. */
  void width(float width) {
    if (this.width != width) {
      this.width = width;
      byItem.clear();
    }
  }

  /** The content width the rows were last placed at, or -1 before they ever were. */
  float width() {
    return width;
  }

  /**
   * The width the column is offered, at which each row's natural width is measured: another one
   * forgets the natural widths measured so far.
   */
  void offered(float offered) {
    if (Float.compare(this.offered, offered) != 0) {
      this.offered = offered;
      Arrays.fill(widths, 0, n, Float.NaN);
      naturals.clear();
    }
  }

  /** The width the natural widths are measured at; NaN before the column was offered one. */
  float offered() {
    return offered;
  }

  /** Row {@code j} is {@code w} wide at the offered width. */
  void natural(int j, float w) {
    forgetWidth(j);
    widths[j] = w;
    naturals.merge(w, 1, Integer::sum);
  }

  /** Whether row {@code j}'s natural width was measured at the offered width. */
  boolean hasWidth(int j) {
    return !Float.isNaN(widths[j]);
  }

  /** The widest natural width of the rows measured at the offered width; 0 when none was. */
  float widest() {
    return naturals.isEmpty() ? 0 : naturals.lastKey();
  }

  private void forgetWidth(int j) {
    float w = widths[j];
    if (!Float.isNaN(w)) {
      naturals.computeIfPresent(w, (k, c) -> c == 1 ? null : c - 1);
      widths[j] = Float.NaN;
    }
  }

  /**
   * The row the split asks to reveal: another one may have changed the keys of rows not drawn since
   * (a key that holds a token), so the next key not found reads the keys again.
   */
  void reveal(Optional<Object> key) {
    if (!key.equals(revealed)) {
      revealed = key;
      freshFor = null;
    }
  }

  /**
   * How many places the sync that made the list now changed, when it changed few; 0 when it changed
   * many or none.
   */
  int changes() {
    return Math.max(0, changes);
  }

  /** The {@code c}th place the sync that made the list now changed. */
  int changed(int c) {
    return changed[c];
  }

  private void note(int j) {
    if (changes >= 0) {
      if (changes < CHANGES) {
        changed[changes++] = j;
      } else {
        changes = -1;
      }
    }
  }

  private void replaced(int j, Object item, Node.Split<M> split) {
    note(j);
    forgetWidth(j);
    var h = byItem.get(item);
    if (h != null) {
      set(j, h, true);
    }
    if (index != null) {
      var key = Key.of(split.key().apply(item));
      rekey(j, key);
    } else {
      keys[j] = null;
    }
  }

  private void appended(int j, Object item, Node.Split<M> split) {
    note(j);
    widths[j] = Float.NaN;
    var h = byItem.get(item);
    if (h != null) {
      add(j, h, 0);
      known[j] = true;
      heights[j] = h;
      knownSum += h;
      knownCount++;
    } else {
      add(j, 0, 1);
      known[j] = false;
      heights[j] = 0;
    }
    keys[j] = null;
    if (index != null) {
      var key = Key.of(split.key().apply(item));
      keys[j] = key;
      var other = index.put(key, j);
      if (other != null && other != j) {
        throw duplicate(key);
      }
    }
  }

  private void removed(int j) {
    forgetWidth(j);
    if (known[j]) {
      add(j, -heights[j], 0);
      knownSum -= heights[j];
      knownCount--;
    } else {
      add(j, 0, -1);
    }
    known[j] = false;
    heights[j] = 0;
    if (index != null && keys[j] != null) {
      index.remove(keys[j], j);
    }
    keys[j] = null;
  }

  private void rekey(int j, Key key) {
    var old = keys[j];
    if (key.equals(old)) {
      return;
    }
    keys[j] = key;
    if (index == null) {
      return;
    }
    if (old != null) {
      index.remove(old, j);
    }
    var other = index.put(key, j);
    if (other != null && other != j) {
      if (other < n && key.equals(keys[other])) {
        throw duplicate(key);
      }
      freshFor = null; // the other place's key is out of date: build the index again when asked
    }
  }

  private static IllegalArgumentException duplicate(Key key) {
    return new IllegalArgumentException("duplicate key among siblings: " + key.value());
  }

  /** Row {@code j}'s height becomes {@code h}, known or an estimate. */
  private void set(int j, float h, boolean measured) {
    if (known[j]) {
      if (measured && heights[j] == h) {
        return;
      }
      add(j, -heights[j], 0);
      knownSum -= heights[j];
      knownCount--;
    } else {
      add(j, 0, -1);
    }
    heights[j] = h;
    known[j] = true;
    add(j, h, 0);
    knownSum += h;
    knownCount++;
  }

  private void grow(int m) {
    if (m <= capacity) {
      return;
    }
    int cap = Math.max(m, Math.max(64, capacity * 2));
    heights = Arrays.copyOf(heights, cap);
    known = Arrays.copyOf(known, cap);
    keys = Arrays.copyOf(keys, cap);
    widths = Arrays.copyOf(widths, cap);
    sums = new double[cap + 1];
    unknowns = new int[cap + 1];
    capacity = cap;
    for (int j = 0; j < n; j++) {
      if (known[j]) {
        add(j, heights[j], 0);
      } else {
        add(j, 0, 1);
      }
    }
  }

  private void add(int j, double h, int unknown) {
    for (int p = j + 1; p <= capacity; p += p & -p) {
      sums[p] += h;
      unknowns[p] += unknown;
    }
  }

  /** What a row whose height is not known yet is taken to be: the mean of those that are. */
  float estimate() {
    return knownCount > 0 ? (float) (knownSum / knownCount) : FIRST_ESTIMATE;
  }

  /** Whether row {@code j}'s height was measured once (else it is the estimate). */
  boolean known(int j) {
    return known[j];
  }

  /** Row {@code j}'s height: measured, or the estimate. */
  float height(int j) {
    return known[j] ? heights[j] : estimate();
  }

  /** From the top of row 0 to the top of row {@code i}: the heights above it, a gap after each. */
  double top(int i) {
    double s = 0;
    long u = 0;
    for (int p = i; p > 0; p -= p & -p) {
      s += sums[p];
      u += unknowns[p];
    }
    return s + u * (double) estimate() + (double) gap * i;
  }

  /** From the top of row 0 to the bottom of the last row: every height and the gaps between. */
  double span() {
    return n == 0 ? 0 : top(n) - gap;
  }

  /**
   * The row that {@code y} (from the top of row 0) falls in or in the gap under: the number of rows
   * whose top and gap lie wholly above it, at most {@link #size}.
   */
  int rowAt(double y) {
    double mean = estimate();
    int pos = 0;
    double at = 0;
    for (int step = Integer.highestOneBit(Math.max(1, capacity)); step > 0; step >>= 1) {
      int next = pos + step;
      if (next <= n) {
        double w = sums[next] + unknowns[next] * mean + (double) gap * step;
        if (at + w <= y) {
          pos = next;
          at += w;
        }
      }
    }
    return pos;
  }

  /**
   * Row {@code j} as drawn: the node drawn last for its key when it is drawn from the same item,
   * context and place at the end and the split does not redraw it, else drawn now.
   */
  Node.Keyed<M> row(int j, Node.Split<M> split) {
    var item = items.get(j);
    var key = Key.of(split.key().apply(item));
    rekey(j, key);
    boolean last = j == n - 1;
    var d = drawn.get(key);
    if (d != null && d.item() == item && d.last() == last && !split.redraws().test(item)) {
      return d.child();
    }
    var child = new Node.Keyed<>(key, Binds.expand(Binds.drawn(split, item)));
    drawn.put(key, new Drawn<>(item, last, child));
    return child;
  }

  /** Row {@code j} was measured {@code h} tall at the width. */
  void measured(int j, float h) {
    set(j, h, true);
    if (byItem.size() >= REMEMBERED) {
      byItem.clear();
    }
    byItem.put(items.get(j), h);
  }

  /** Forgets the drawn rows beyond {@code keep} when it holds many more than were drawn now. */
  void trim(Set<Key> keep) {
    if (drawn.size() > Math.max(1024, 4 * keep.size())) {
      drawn.keySet().retainAll(keep);
    }
  }

  /**
   * The place of the row keyed {@code key}, or -1: from the index of keys, built from every item
   * the first time one is asked for (and again, once, when a key asked for is missing from a list
   * whose keys the split may have changed), then kept up to date by each sync.
   */
  int indexOf(Key key, Node.Split<M> split) {
    if (index != null) {
      var at = index.get(key);
      if (at != null) {
        return at;
      }
      if (freshFor == items) {
        return -1;
      }
    }
    index = new HashMap<>(Math.max(16, n * 2));
    for (int j = 0; j < n; j++) {
      var k = Key.of(split.key().apply(items.get(j)));
      keys[j] = k;
      if (index.put(k, j) != null) {
        throw duplicate(k);
      }
    }
    freshFor = items;
    var at = index.get(key);
    return at == null ? -1 : at;
  }

  /**
   * Whether {@code list}, a list this memo was synced to, holds an item keyed {@code key}: the list
   * now, or the one before the last change when that change touched few places; else by reading
   * {@code list} whole.
   */
  boolean held(List<?> list, Key key, Node.Split<M> split) {
    if (list == items) {
      return indexOf(key, split) >= 0;
    }
    if (list == before && changes >= 0) {
      int j = indexOf(key, split);
      if (j >= 0 && j < beforeCount && !touched(j)) {
        return true;
      }
      for (int c = 0; c < changes; c++) {
        int at = changed[c];
        if (at < beforeCount && key.equals(Key.of(split.key().apply(before.get(at))))) {
          return true;
        }
      }
      return false;
    }
    for (var item : list) {
      if (key.equals(Key.of(split.key().apply(item)))) {
        return true;
      }
    }
    return false;
  }

  private boolean touched(int j) {
    for (int c = 0; c < changes; c++) {
      if (changed[c] == j) {
        return true;
      }
    }
    return false;
  }
}
