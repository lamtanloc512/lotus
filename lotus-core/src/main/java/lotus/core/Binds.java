package lotus.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.api.Axis;
import lotus.api.Key;
import lotus.api.Node;

/**
 * Replaces the {@link Node.Bind}s of a tree with what they draw, keeping the last frame's node
 * wherever a bind's value is equal to the one its place had then. A pure function of the tree and
 * the last {@link Table}; the table it gives back holds exactly the binds of this tree, so it never
 * grows past one frame.
 *
 * <p>Laws ({@code BindsLawsTest}): the result equals {@link #expand} of the tree, whatever table it
 * started from; a bind whose value is equal to the last frame's at its place gives the last frame's
 * instance; the table lists every bind of the expanded tree, and nothing else.
 */
public final class Binds {

  private Binds() {}

  /**
   * What a frame's binds drew: per place, the value and the node it drew, and the binds that node
   * holds. Also the boxes walked in that frame that held no bind, so the next frame does not walk
   * them again. Value type: never changed once made.
   */
  public static final class Table {

    /** No binds yet. */
    public static final Table EMPTY = new Table(Map.of(), Map.of(), Map.of(), Map.of());

    private final Map<NodeId, Drawn> drawn;
    private final Map<Node<?>, Boolean> plain;
    private final Map<NodeId, Node.Keyed<?>> keyed;
    private final Map<NodeId, Spread> splits;

    private Table(
        Map<NodeId, Drawn> drawn,
        Map<Node<?>, Boolean> plain,
        Map<NodeId, Node.Keyed<?>> keyed,
        Map<NodeId, Spread> splits) {
      this.drawn = drawn;
      this.plain = plain;
      this.keyed = keyed;
      this.splits = splits;
    }

    /** How many binds the frame had. */
    public int size() {
      return drawn.size();
    }
  }

  /** A bind's value, the node it drew, and the binds, splits and keyed binds inside that node. */
  private record Drawn(Object value, Node<?> node, Inside inside) {}

  /**
   * What a drawn bind holds, by place: the binds, the splits and the keyed binds drawn inside it,
   * at every depth, so a bind kept whole keeps them all for the next frame.
   */
  private record Inside(
      List<Map.Entry<NodeId, Drawn>> binds,
      List<Map.Entry<NodeId, Spread>> splits,
      List<Map.Entry<NodeId, Node.Keyed<?>>> keyed) {

    static final Inside NONE = new Inside(List.of(), List.of(), List.of());

    Inside {
      binds = List.copyOf(binds);
      splits = List.copyOf(splits);
      keyed = List.copyOf(keyed);
    }
  }

  /** The binds, splits and keyed binds found while a bind is drawn. */
  private static final class Gathered {
    final List<Map.Entry<NodeId, Drawn>> binds = new ArrayList<>();
    final List<Map.Entry<NodeId, Spread>> splits = new ArrayList<>();
    final List<Map.Entry<NodeId, Node.Keyed<?>>> keyed = new ArrayList<>();

    void addAll(Inside inside) {
      binds.addAll(inside.binds());
      splits.addAll(inside.splits());
      keyed.addAll(inside.keyed());
    }

    Inside made() {
      return binds.isEmpty() && splits.isEmpty() && keyed.isEmpty()
          ? Inside.NONE
          : new Inside(binds, splits, keyed);
    }
  }

  /**
   * What a split drew: its items and context, and per item its key and keyed child. Never changed
   * once made.
   */
  private record Spread(List<?> items, Object context, Key[] keys, Node.Keyed<?>[] children) {}

  /** The tree with its binds replaced, and the table for the next frame. */
  public record Resolved<M>(Node<M> tree, Table table) {

    public Resolved {
      Objects.requireNonNull(tree, "tree");
      Objects.requireNonNull(table, "table");
    }
  }

  /**
   * {@code tree} with its binds replaced, reusing what {@code last} drew for values that did not
   * change. A lazy column's split ({@link lotus.api.Style#lazy}) is left in place: layout draws
   * only the rows it places (ADR 0126).
   */
  public static <M> Resolved<M> resolve(Node<M> tree, Table last) {
    var walk = new Walk(last);
    var out = walk.resolve(tree, NodeId.ROOT);
    return new Resolved<>(out, new Table(walk.drawn, walk.plain, walk.keyed, walk.splits));
  }

  /**
   * {@code tree} with every bind replaced by what it draws, from nothing: the meaning of a tree
   * with binds.
   */
  public static <M> Node<M> expand(Node<M> tree) {
    return switch (tree) {
      case Node.Bind<M> b -> expand(rendered(b));
      case Node.Keyed<M>(var key, var inner) -> new Node.Keyed<>(key, expand(inner));
      case Node.Box<M> box -> {
        var children = new ArrayList<Node<M>>(box.children().size());
        for (var child : box.children()) {
          if (child instanceof Node.Split<M> split) {
            for (var item : split.items()) {
              children.add(
                  new Node.Keyed<>(Key.of(split.key().apply(item)), expand(drawn(split, item))));
            }
          } else {
            children.add(expand(child));
          }
        }
        yield new Node.Box<>(box.axis(), children, box.style(), box.handlers());
      }
      case Node.Split<M> _ -> throw new IllegalStateException("a split is only ever a box's child");
      case Node.Text<M> _,
          Node.Input<M> _,
          Node.Editor<M> _,
          Node.Graphic<M> _,
          Node.Picture<M> _,
          Node.Drawing<M> _,
          Node.Grid<M> _,
          Node.Spacer<M> _ ->
          tree;
    };
  }

  /** What {@code split} draws for {@code item}, checked to be neither keyed nor a split. */
  static <M> Node<M> drawn(Node.Split<M> split, Object item) {
    var node =
        Objects.requireNonNull(split.render().apply(item, split.context()), "a split drew null");
    if (node instanceof Node.Keyed<M> || node instanceof Node.Split<M>) {
      throw new IllegalStateException("a split draws an unkeyed node that is not a split");
    }
    return node;
  }

  /**
   * Whether {@code box} is a column whose first split layout draws row by row: a lazy column that
   * does not scroll sideways and whose other children are all keyed.
   */
  static boolean lazy(Node.Box<?> box) {
    if (box.axis() != Axis.COLUMN || !box.style().lazy().orElse(false) || box.style().scrollsX()) {
      return false;
    }
    for (var child : box.children()) {
      if (!(child instanceof Node.Keyed<?> || child instanceof Node.Split<?>)) {
        return false;
      }
    }
    return true;
  }

  private static <M> Node<M> rendered(Node.Bind<M> b) {
    var node = Objects.requireNonNull(b.render().apply(b.value()), "a bind drew null");
    if (node instanceof Node.Keyed<M> || node instanceof Node.Bind<M>) {
      throw new IllegalStateException(
          "a bind draws an unkeyed node that is not a bind; key the bind instead");
    }
    return node;
  }

  /** One frame's walk: what it found so far, and where binds drawn now record what they hold. */
  private static final class Walk {

    private final Table last;
    private final Map<NodeId, Drawn> drawn = new HashMap<>();
    private final Map<Node<?>, Boolean> plain = new IdentityHashMap<>();
    private final Map<NodeId, Node.Keyed<?>> keyed =
        new HashMap<>(); // a keyed bind's key around what it drew
    private final Map<NodeId, Spread> splits = new HashMap<>();
    private Gathered inside; // what the bind being drawn holds, or null at the top

    Walk(Table last) {
      this.last = last;
    }

    <M> Node<M> resolve(Node<M> node, NodeId id) {
      return switch (node) {
        case Node.Bind<M> b -> bind(b, id);
        case Node.Keyed<M>(var key, var inner) -> {
          var out = resolve(inner, id);
          yield out == inner
              ? node
              : inner instanceof Node.Bind<M> ? keyed(key, out, id) : new Node.Keyed<>(key, out);
        }
        case Node.Box<M> box -> box(box, id);
        case Node.Split<M> _ ->
            throw new IllegalStateException("a split is only ever a box's child");
        case Node.Text<M> _,
            Node.Input<M> _,
            Node.Editor<M> _,
            Node.Graphic<M> _,
            Node.Picture<M> _,
            Node.Drawing<M> _,
            Node.Grid<M> _,
            Node.Spacer<M> _ ->
            node;
      };
    }

    /**
     * {@code out} under {@code key}: the last frame's keyed node when it held the same node under
     * the same key.
     */
    @SuppressWarnings(
        "unchecked") // a place's node was drawn for the same program, so for the same M
    private <M> Node.Keyed<M> keyed(Key key, Node<M> out, NodeId id) {
      var before = last.keyed.get(id);
      var made =
          before != null && before.node() == out && before.key().equals(key)
              ? (Node.Keyed<M>) before
              : new Node.Keyed<>(key, out);
      keyed.put(id, made);
      if (inside != null) {
        inside.keyed.add(Map.entry(id, made));
      }
      return made;
    }

    @SuppressWarnings(
        "unchecked") // a place's node was drawn for the same program, so for the same M
    private <M> Node<M> bind(Node.Bind<M> b, NodeId id) {
      var before = last.drawn.get(id);
      if (before != null && before.value().equals(b.value())) {
        keep(id, before);
        return (Node<M>) before.node();
      }
      var outer = inside;
      inside = new Gathered();
      try {
        var out = resolve(rendered(b), id);
        var made = new Drawn(b.value(), out, inside.made());
        inside = outer;
        put(id, made);
        return out;
      } finally {
        inside = outer;
      }
    }

    /**
     * Keeps the last frame's {@code d} at {@code id} with everything drawn inside it: its binds,
     * its splits and its keyed binds, so the frame that draws it again reuses their rows and nodes.
     */
    private void keep(NodeId id, Drawn d) {
      put(id, d);
      for (var e : d.inside().binds()) {
        drawn.put(e.getKey(), e.getValue());
      }
      for (var e : d.inside().splits()) {
        splits.put(e.getKey(), e.getValue());
      }
      for (var e : d.inside().keyed()) {
        keyed.put(e.getKey(), e.getValue());
      }
    }

    private void put(NodeId id, Drawn d) {
      drawn.put(id, d);
      if (inside != null) {
        inside.binds.add(Map.entry(id, d));
        inside.addAll(d.inside());
      }
    }

    /**
     * Adds the children {@code split} draws to {@code out}: the last frame's child for an item that
     * is the same instance under the same key, with an equal context, at the end or not as before,
     * and not redrawn every frame.
     */
    @SuppressWarnings(
        "unchecked") // a place's children were drawn for the same program, so for the same M
    private <M> void spread(Node.Split<M> split, NodeId at, List<Node<M>> out) {
      var before = last.splits.get(at);
      var items = split.items();
      int n = items.size();
      var keys = new Key[n];
      var children = (Node.Keyed<M>[]) new Node.Keyed<?>[n];
      boolean context = before != null && before.context().equals(split.context());
      int was = before == null ? 0 : before.items().size();
      Map<Key, Integer> byKey = null;
      for (int j = 0; j < n; j++) {
        var item = items.get(j);
        int from = -1;
        if (j < was && before.items().get(j) == item) {
          keys[j] = before.keys()[j];
          from = j;
        } else {
          keys[j] = Key.of(split.key().apply(item));
          if (j < was && before.keys()[j].equals(keys[j])) {
            from = j;
          } else if (before != null) {
            if (byKey == null) {
              byKey = new HashMap<>();
              for (int b = 0; b < was; b++) {
                byKey.put(before.keys()[b], b);
              }
            }
            from = byKey.getOrDefault(keys[j], -1);
          }
        }
        boolean keep =
            from >= 0
                && context
                && before.items().get(from) == item
                && (from == was - 1) == (j == n - 1)
                && !split.redraws().test(item);
        children[j] =
            keep
                ? (Node.Keyed<M>) before.children()[from]
                : new Node.Keyed<>(keys[j], expand(drawn(split, item)));
        out.add(children[j]);
      }
      var spread = new Spread(items, split.context(), keys, children);
      splits.put(at, spread);
      if (inside != null) {
        inside.splits.add(Map.entry(at, spread));
      }
    }

    private <M> Node<M> box(Node.Box<M> box, NodeId id) {
      if (last.plain.containsKey(box) || plain.containsKey(box)) {
        plain.put(box, Boolean.TRUE);
        return box;
      }
      var children = box.children();
      List<Node<M>> out = null;
      int binds = drawn.size();
      boolean lazy = lazy(box);
      for (int i = 0; i < children.size(); i++) {
        var child = children.get(i);
        if (child instanceof Node.Split<M> split && lazy) {
          lazy = false; // the first split of a lazy column is drawn by layout, row by row
          if (out != null) {
            out.add(split);
          }
          continue;
        }
        if (child instanceof Node.Split<M> split) {
          if (out == null) {
            out = new ArrayList<>(children.size() + split.items().size());
            out.addAll(children.subList(0, i));
          }
          spread(split, id.child(i), out);
          continue;
        }
        var step =
            child instanceof Node.Keyed<M> k ? k.key() : (Object) (out == null ? i : out.size());
        var resolved = resolve(child, id.child(step));
        if (resolved != child && out == null) {
          out = new ArrayList<>(children.size());
          out.addAll(children.subList(0, i));
        }
        if (out != null) {
          out.add(resolved);
        }
      }
      if (out == null) {
        if (drawn.size() == binds) {
          plain.put(box, Boolean.TRUE);
        }
        return box;
      }
      return new Node.Box<>(box.axis(), out, box.style(), box.handlers());
    }
  }
}
