package lotus.agent;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * An immutable list that shares its structure with the lists made from it: a trie of 32-wide nodes
 * with the last node kept apart, so {@link #with}, {@link #plus} and {@link #dropLast} copy only
 * the path to one element, O(log n), however long the list is. A session's transcript is one, so a
 * streamed piece costs the same at 100 items and at 10,000.
 *
 * <p>Laws (SeqLawsTest): every operation gives the list {@link java.util.ArrayList} would give for
 * the same operation; the list it was made from is unchanged; it holds no null.
 */
final class Seq<E> extends AbstractList<E> implements RandomAccess {

  private static final int BITS = 5;
  private static final int WIDTH = 1 << BITS;
  private static final int MASK = WIDTH - 1;
  private static final Object[] NONE = new Object[0];
  private static final Seq<?> EMPTY = new Seq<>(0, BITS, new Object[WIDTH], NONE);

  private final int size;
  private final int shift;
  private final Object[] root;
  private final Object[] tail;

  private Seq(int size, int shift, Object[] root, Object[] tail) {
    this.size = size;
    this.shift = shift;
    this.root = root;
    this.tail = tail;
  }

  /** The empty list. */
  @SuppressWarnings("unchecked")
  static <E> Seq<E> empty() {
    return (Seq<E>) EMPTY;
  }

  /**
   * {@code items} as a list of this kind: itself when it is one already.
   *
   * @throws NullPointerException if {@code items} holds a null
   */
  @SuppressWarnings("unchecked")
  static <E> Seq<E> copyOf(Collection<? extends E> items) {
    if (items instanceof Seq<?> seq) {
      return (Seq<E>) seq;
    }
    Seq<E> out = empty();
    for (E item : items) {
      out = out.plus(item);
    }
    return out;
  }

  @Override
  public int size() {
    return size;
  }

  @Override
  @SuppressWarnings("unchecked")
  public E get(int index) {
    Objects.checkIndex(index, size);
    return (E) node(index)[index & MASK];
  }

  /** This list with {@code item} at {@code index} in place of what was there. */
  Seq<E> with(int index, E item) {
    Objects.checkIndex(index, size);
    Objects.requireNonNull(item, "item");
    if (index >= tailStart()) {
      var copy = tail.clone();
      copy[index & MASK] = item;
      return new Seq<>(size, shift, root, copy);
    }
    return new Seq<>(size, shift, set(shift, root, index, item), tail);
  }

  /** This list with {@code item} after its last element. */
  Seq<E> plus(E item) {
    Objects.requireNonNull(item, "item");
    if (size - tailStart() < WIDTH) {
      var copy = Arrays.copyOf(tail, tail.length + 1);
      copy[tail.length] = item;
      return new Seq<>(size + 1, shift, root, copy);
    }
    Object[] top;
    int depth = shift;
    if ((size >>> BITS) > (1 << shift)) {
      top = new Object[WIDTH];
      top[0] = root;
      top[1] = path(shift, tail);
      depth += BITS;
    } else {
      top = push(shift, root, tail);
    }
    return new Seq<>(size + 1, depth, top, new Object[] {item});
  }

  /** This list without its last {@code n} elements; empty when {@code n} is its size or more. */
  Seq<E> dropLast(int n) {
    if (n < 0) {
      throw new IllegalArgumentException("n < 0: " + n);
    }
    if (n >= size) {
      return empty();
    }
    var out = this;
    for (int i = 0; i < n; i++) {
      out = out.pop();
    }
    return out;
  }

  private Seq<E> pop() {
    if (size == 1) {
      return empty();
    }
    if (size - tailStart() > 1) {
      return new Seq<>(size - 1, shift, root, Arrays.copyOf(tail, tail.length - 1));
    }
    var last = node(size - 2);
    var top = popped(shift, root);
    int depth = shift;
    if (top == null) {
      top = new Object[WIDTH];
    }
    if (shift > BITS && top[1] == null) {
      top = (Object[]) top[0];
      depth -= BITS;
    }
    return new Seq<>(size - 1, depth, top, last);
  }

  private int tailStart() {
    return size < WIDTH ? 0 : ((size - 1) >>> BITS) << BITS;
  }

  private Object[] node(int index) {
    if (index >= tailStart()) {
      return tail;
    }
    var at = root;
    for (int level = shift; level > 0; level -= BITS) {
      at = (Object[]) at[(index >>> level) & MASK];
    }
    return at;
  }

  private static Object[] set(int level, Object[] at, int index, Object item) {
    var copy = at.clone();
    if (level == 0) {
      copy[index & MASK] = item;
    } else {
      int slot = (index >>> level) & MASK;
      copy[slot] = set(level - BITS, (Object[]) at[slot], index, item);
    }
    return copy;
  }

  private Object[] push(int level, Object[] parent, Object[] leaf) {
    int slot = ((size - 1) >>> level) & MASK;
    var copy = parent.clone();
    copy[slot] =
        level == BITS
            ? leaf
            : parent[slot] != null
                ? push(level - BITS, (Object[]) parent[slot], leaf)
                : path(level - BITS, leaf);
    return copy;
  }

  private static Object[] path(int level, Object[] leaf) {
    if (level == 0) {
      return leaf;
    }
    var at = new Object[WIDTH];
    at[0] = path(level - BITS, leaf);
    return at;
  }

  private Object[] popped(int level, Object[] at) {
    int slot = ((size - 2) >>> level) & MASK;
    if (level > BITS) {
      var child = popped(level - BITS, (Object[]) at[slot]);
      if (child == null && slot == 0) {
        return null;
      }
      var copy = at.clone();
      copy[slot] = child;
      return copy;
    }
    if (slot == 0) {
      return null;
    }
    var copy = at.clone();
    copy[slot] = null;
    return copy;
  }
}
