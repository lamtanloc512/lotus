package lotus.studio.domain.editor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import lotus.api.Axis;

/**
 * Split panes: the editor area as a tree of panes, each a {@link Leaf} that shows some of the open
 * files, split in two along an axis by a {@link Split}. Value type, pure.
 *
 * <p>The editor's tab list stays the one list of open files, and the file it shows is the focused
 * pane's; a pane holds the files it shows, in the tab list's order. After each message {@link
 * #sync} brings the tree in line with the tabs: closed files leave every pane, a pane that loses
 * its last file goes and its neighbour takes its room, a file made the shown one joins the focused
 * pane, and a file in no pane joins it too. One file can be in two panes (Split Right shows the
 * same file beside itself); each pane's editor keeps its own caret and scroll.
 *
 * <p>A tab dragged over a pane's editor can split it: its edges are drop zones ({@link Zone}), and
 * dropping on one puts the file in a new pane on that side ({@link #splitAt}); the middle moves it
 * into the pane. While a tab is dragged, {@link #drop} says where it would land.
 *
 * @param root the tree
 * @param focused the id of the focused leaf
 * @param drop the tab being dragged, if one is, and where it would land now
 */
public record Panes(Pane root, int focused, Optional<Drop> drop) {

  public Panes {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(drop, "drop");
  }

  /** No tab being dragged. */
  public Panes(Pane root, int focused) {
    this(root, focused, Optional.empty());
  }

  /** One pane, showing nothing yet. */
  public static final Panes ONE = new Panes(new Leaf(0, List.of(), Optional.empty()), 0);

  /** A node of the tree. */
  public sealed interface Pane permits Leaf, Split {
    int id();
  }

  /** A pane: the files it holds and the one it shows. */
  public record Leaf(int id, List<Path> tabs, Optional<Path> shown) implements Pane {
    public Leaf {
      tabs = List.copyOf(tabs);
      Objects.requireNonNull(shown, "shown");
    }
  }

  /**
   * Two panes side by side ({@link Axis#ROW}) or one over the other ({@link Axis#COLUMN}); {@code
   * ratio} is the first's share of the room, from {@link #MIN} to {@code 1 - MIN}.
   */
  public record Split(int id, Axis axis, float ratio, Pane first, Pane second) implements Pane {
    public Split {
      Objects.requireNonNull(axis, "axis");
      Objects.requireNonNull(first, "first");
      Objects.requireNonNull(second, "second");
      ratio = Float.isNaN(ratio) ? 0.5f : Math.max(MIN, Math.min(1 - MIN, ratio));
    }
  }

  /** The least share of a split a pane keeps. */
  public static final float MIN = 0.1f;

  private Panes with(Pane root, int focused) {
    return new Panes(root, focused, Optional.empty());
  }

  private Panes with(Pane root, int focused, Optional<Drop> drop) {
    return new Panes(root, focused, drop);
  }

  // ---- reading

  /** The leaves, first to last (left to right, top to bottom). */
  public List<Leaf> leaves() {
    var out = new ArrayList<Leaf>();
    collect(root, out);
    return out;
  }

  private static void collect(Pane p, List<Leaf> out) {
    switch (p) {
      case Leaf l -> out.add(l);
      case Split s -> {
        collect(s.first(), out);
        collect(s.second(), out);
      }
    }
  }

  /** The splits, outer first. */
  public List<Split> splits() {
    var out = new ArrayList<Split>();
    splits(root, out);
    return out;
  }

  private static void splits(Pane p, List<Split> out) {
    if (p instanceof Split s) {
      out.add(s);
      splits(s.first(), out);
      splits(s.second(), out);
    }
  }

  /** Leaf {@code id}, if there is one. */
  public Optional<Leaf> leaf(int id) {
    return find(root, id);
  }

  private static Optional<Leaf> find(Pane p, int id) {
    return switch (p) {
      case Leaf l -> l.id() == id ? Optional.of(l) : Optional.empty();
      case Split s -> find(s.first(), id).or(() -> find(s.second(), id));
    };
  }

  /** The focused leaf (the first when the focus names none). */
  public Leaf focusedLeaf() {
    return leaf(focused).orElseGet(() -> leaves().getFirst());
  }

  /** More than one pane. */
  public boolean split() {
    return root instanceof Split;
  }

  /** The leaves that hold {@code file}. */
  public List<Leaf> holding(Path file) {
    return leaves().stream().filter(l -> l.tabs().contains(file)).toList();
  }

  /**
   * Where a part of the tree lies in the editor area, as fractions of its width and height. Value
   * type.
   */
  public record Room(float x, float y, float width, float height) {
    /** The whole area. */
    public static final Room ALL = new Room(0, 0, 1, 1);
  }

  /**
   * Where each node lies in the editor area, by id: a split gives its first side {@code ratio} of
   * its room along its axis and the second the rest. Laws: the leaves' rooms tile the area; a
   * single pane's room is all of it.
   */
  public Map<Integer, Room> rooms() {
    var out = new HashMap<Integer, Room>();
    rooms(root, Room.ALL, out);
    return out;
  }

  private static void rooms(Pane p, Room r, Map<Integer, Room> out) {
    out.put(p.id(), r);
    if (p instanceof Split s) {
      if (s.axis() == Axis.ROW) {
        float w = r.width() * s.ratio();
        rooms(s.first(), new Room(r.x(), r.y(), w, r.height()), out);
        rooms(s.second(), new Room(r.x() + w, r.y(), r.width() - w, r.height()), out);
      } else {
        float h = r.height() * s.ratio();
        rooms(s.first(), new Room(r.x(), r.y(), r.width(), h), out);
        rooms(s.second(), new Room(r.x(), r.y() + h, r.width(), r.height() - h), out);
      }
    }
  }

  private int nextId() {
    return maxId(root) + 1;
  }

  private static int maxId(Pane p) {
    return switch (p) {
      case Leaf l -> l.id();
      case Split s -> Math.max(s.id(), Math.max(maxId(s.first()), maxId(s.second())));
    };
  }

  // ---- changes

  /**
   * The focused pane split along {@code axis}: a new pane after it shows its file and takes the
   * focus. The pane split keeps its id, so its editor keeps its place.
   */
  public Panes splitFocused(Axis axis) {
    var at = focusedLeaf();
    int split = nextId();
    var fresh = new Leaf(split + 1, at.shown().stream().toList(), at.shown());
    return with(replace(root, at.id(), l -> new Split(split, axis, 0.5f, l, fresh)), fresh.id());
  }

  /**
   * {@code count} panes of equal size side by side ({@link Axis#ROW}) or stacked ({@link
   * Axis#COLUMN}), in place of every pane: each other pane holds and shows one of the open files
   * ({@code open}) after {@code shown}, or {@code shown} again when there are no more, and the
   * first holds the rest and shows {@code shown}, so a file is in one pane while there are enough.
   * The first is focused. With no file open, or a count of one, a single pane.
   *
   * <p>Laws ({@code PanesLayoutLawsTest}): it has {@code count} leaves when a file is open, else
   * one; every open file is in a leaf; the focused leaf shows {@code shown}.
   */
  public static Panes layout(int count, Axis axis, List<Path> open, Optional<Path> shown) {
    var first = shown.filter(open::contains).or(() -> open.stream().findFirst());
    if (first.isEmpty() || count <= 1) {
      return new Panes(new Leaf(0, open, first), 0);
    }
    var main = first.get();
    var others = new ArrayList<Path>();
    int from = Math.max(0, open.indexOf(main));
    for (int i = 1; i < open.size() && others.size() < count - 1; i++) {
      others.add(open.get((from + i) % open.size()));
    }
    while (others.size() < count - 1) {
      others.add(main);
    }
    int id = 0;
    var leaves = new ArrayList<Pane>();
    leaves.add(
        new Leaf(
            id++,
            open.stream().filter(t -> t.equals(main) || !others.contains(t)).toList(),
            first));
    for (var file : others) {
      leaves.add(new Leaf(id++, List.of(file), Optional.of(file)));
    }
    Pane tree = leaves.getLast();
    for (int i = leaves.size() - 2; i >= 0; i--) {
      tree = new Split(id++, axis, 1f / (leaves.size() - i), leaves.get(i), tree);
    }
    return new Panes(tree, 0);
  }

  /** The focus on leaf {@code id}, if there is one. */
  public Panes focus(int id) {
    return id != focused && leaf(id).isPresent() ? with(root, id, drop) : this;
  }

  /** The leaf {@code delta} after the focused one, round the ends. */
  public Panes focusNext(int delta) {
    var all = leaves();
    int i = all.indexOf(focusedLeaf());
    return focus(all.get(Math.floorMod(i + delta, all.size())).id());
  }

  /** The least width (or height) a pane keeps when its divider is dragged, in logical pixels. */
  public static final float PANE_MIN = 160;

  /**
   * {@code ratio} kept in the range that leaves each side of a split {@code size} pixels across at
   * least {@link #PANE_MIN}, or half each when it has less than twice that; {@code size <= 0} (not
   * known) keeps a twentieth of it on each side.
   */
  public static float clampRatio(float ratio, float size) {
    float least = size <= 0 ? 0.05f : Math.min(PANE_MIN / size, 0.5f);
    return Math.clamp(ratio, least, 1 - least);
  }

  /** Split {@code id} giving its first pane {@code ratio} of the room. */
  public Panes resize(int id, float ratio) {
    return with(
        map(
            root,
            p ->
                p instanceof Split s && s.id() == id
                    ? new Split(s.id(), s.axis(), ratio, s.first(), s.second())
                    : p),
        focused,
        drop);
  }

  /** Leaf {@code leaf} showing {@code file}, which it gains if it lacks it. */
  public Panes show(int leaf, Path file) {
    return with(
        replace(
            root,
            leaf,
            l ->
                l.shown().filter(file::equals).isPresent()
                    ? l
                    : new Leaf(
                        l.id(),
                        l.tabs().contains(file) ? l.tabs() : append(l.tabs(), file),
                        Optional.of(file))),
        focused,
        drop);
  }

  /**
   * {@code file} taken out of leaf {@code leaf} alone, which then shows the tab beside it; the pane
   * goes if it held nothing else.
   */
  public Panes dropFrom(int leaf, Path file) {
    var found = leaf(leaf);
    if (found.isEmpty() || !found.get().tabs().contains(file)) {
      return this;
    }
    var at = found.get();
    var rest = at.tabs().stream().filter(t -> !t.equals(file)).toList();
    var shown =
        at.shown()
            .filter(s -> !s.equals(file))
            .or(() -> neighbour(at.tabs(), Optional.of(file), rest));
    var next = with(replace(root, at.id(), l -> new Leaf(l.id(), rest, shown)), focused, drop);
    return rest.isEmpty() ? next.collapse() : next;
  }

  /**
   * Leaf {@code leaf} gone with its files, its split's other side in its place; the panes as they
   * were when it is the only one.
   */
  public Panes close(int leaf) {
    if (!split() || leaf(leaf).isEmpty()) {
      return this;
    }
    return with(replace(root, leaf, l -> new Leaf(l.id(), List.of(), Optional.empty())), focused)
        .collapse();
  }

  /**
   * The panes after {@code from} was renamed {@code to} (a file, or a folder with the files under
   * it): each pane holds and shows the same files at their new place.
   */
  public Panes moved(Path from, Path to) {
    UnaryOperator<Path> at =
        p -> p.startsWith(from) ? to.resolve(from.relativize(p).toString()).normalize() : p;
    return with(
        map(
            root,
            p ->
                p instanceof Leaf l && (l.tabs().stream().anyMatch(t -> t.startsWith(from)))
                    ? new Leaf(l.id(), l.tabs().stream().map(at).toList(), l.shown().map(at))
                    : p),
        focused);
  }

  // ---- drag to split

  /**
   * A part of a pane's editor a dragged tab can be dropped on: its middle, which moves the file
   * into the pane, or one of its edges, which splits the pane and puts the file in a new pane on
   * that side.
   */
  public enum Zone {
    CENTER,
    LEFT,
    RIGHT,
    TOP,
    BOTTOM;

    /** The axis a drop on this edge splits along: side by side for left and right. */
    public Axis axis() {
      return this == LEFT || this == RIGHT ? Axis.ROW : Axis.COLUMN;
    }

    /** Whether the new pane comes before the pane it splits (on the left, or above). */
    public boolean before() {
      return this == LEFT || this == TOP;
    }
  }

  /** Zone {@code zone} of pane {@code leaf}: the key the view puts on that part of the pane. */
  public record Target(int leaf, Zone zone) {
    public Target {
      Objects.requireNonNull(zone, "zone");
    }
  }

  /** The key of the pill of {@code file} in pane {@code leaf}'s tab strip. */
  public record TabKey(int leaf, Path file) {}

  /** The key of pane {@code leaf}'s tab strip, where a tab dropped joins the pane. */
  public record StripKey(int leaf) {}

  /**
   * Where a dragged tab lands in a tab strip: pane {@code leaf}, before or after the tab of {@code
   * onto} (as {@link #moved} puts it), or at its end.
   */
  public record Landing(int leaf, Optional<Path> onto) {
    public Landing {
      Objects.requireNonNull(onto, "onto");
    }
  }

  /**
   * The tab of {@code file} is being dragged from pane {@code from}, and would land, if dropped
   * now, on {@code target}, a zone of a pane's editor, or {@code strip}, a place in a tab strip
   * (neither when it is over nothing, or where it would change nothing).
   */
  public record Drop(int from, Path file, Optional<Target> target, Optional<Landing> strip) {
    public Drop {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(target, "target");
      Objects.requireNonNull(strip, "strip");
    }
  }

  /** The innermost zone of one of these panes among the keys {@code over}. Pure. */
  public Optional<Target> zoneAt(List<Object> over) {
    for (var key : over) {
      if (key instanceof Target t && leaf(t.leaf()).isPresent()) {
        return Optional.of(t);
      }
    }
    return Optional.empty();
  }

  /** The innermost tab pill or tab strip of one of these panes among the keys {@code over}. */
  public Optional<Landing> landing(List<Object> over) {
    for (var key : over) {
      if (key instanceof TabKey t && leaf(t.leaf()).isPresent()) {
        return Optional.of(new Landing(t.leaf(), Optional.of(t.file())));
      }
      if (key instanceof StripKey s && leaf(s.leaf()).isPresent()) {
        return Optional.of(new Landing(s.leaf(), Optional.empty()));
      }
    }
    return Optional.empty();
  }

  /**
   * Whether dropping {@code file}'s tab of pane {@code from} on {@code target} changes anything:
   * the middle of another pane, or an edge of any pane but the tab's own when it holds that file
   * alone.
   */
  public boolean moves(int from, Path file, Target target) {
    var at = leaf(target.leaf());
    if (at.isEmpty()) {
      return false;
    }
    if (target.zone() == Zone.CENTER) {
      return target.leaf() != from;
    }
    return !(target.leaf() == from && at.get().tabs().equals(List.of(file)));
  }

  /**
   * Whether dropping {@code file}'s tab of pane {@code from} on {@code landing} changes anything:
   * onto another tab, or into another pane.
   */
  public boolean lands(int from, Path file, Landing landing) {
    if (leaf(landing.leaf()).isEmpty() || landing.onto().filter(file::equals).isPresent()) {
      return false;
    }
    return landing.leaf() != from || landing.onto().isPresent();
  }

  /**
   * Pane {@code leaf} split along {@code zone}'s axis with a new pane on {@code zone}'s side that
   * holds and shows {@code file} alone and takes the focus; the pane split keeps its files. For
   * {@link Zone#CENTER}, or a pane there is not, the panes as they were.
   */
  public Panes splitAt(int leaf, Zone zone, Path file) {
    if (zone == Zone.CENTER || leaf(leaf).isEmpty()) {
      return this;
    }
    int split = nextId();
    var fresh = new Leaf(split + 1, List.of(file), Optional.of(file));
    return with(
        replace(
            root,
            leaf,
            l ->
                zone.before()
                    ? new Split(split, zone.axis(), 0.5f, fresh, l)
                    : new Split(split, zone.axis(), 0.5f, l, fresh)),
        fresh.id(),
        drop);
  }

  /** These panes with {@code d} as where a dragged tab would land. */
  public Panes dropping(Optional<Drop> d) {
    return d.equals(drop) ? this : with(root, focused, d);
  }

  /**
   * The list {@code tabs} with {@code file} moved onto {@code onto}'s place: after it when it came
   * from before it, else before it. Pure; the same files, in another order.
   */
  public static List<Path> moved(List<Path> tabs, Path file, Path onto) {
    int from = tabs.indexOf(file);
    int to = tabs.indexOf(onto);
    if (from < 0 || to < 0 || from == to) {
      return tabs;
    }
    var out = new ArrayList<>(tabs);
    out.add(to, out.remove(from));
    return out;
  }

  /** Whether {@link #moved} puts {@code file} after {@code onto}: the side a drop's bar is on. */
  public static boolean after(List<Path> tabs, Path file, Path onto) {
    int from = tabs.indexOf(file);
    int to = tabs.indexOf(onto);
    return from >= 0 && to >= 0 && from < to;
  }

  // ---- keeping in line with the tabs

  /** The panes after {@link #sync}, and the file the focused pane shows. */
  public record Synced(Panes panes, Optional<Path> shown) {}

  /**
   * The panes brought in line with the open files {@code open} (in tab order) when the one shown is
   * {@code shown}. Pure; idempotent; every open file ends in a pane, every pane holds only open
   * files and shows one it holds, no pane is empty but a lone one, and the focused pane shows
   * {@code shown}, unless the focused pane's own file was closed and {@code shown} is only another
   * pane's: then it shows its neighbour, which becomes the one shown.
   */
  public Synced sync(List<Path> open, Optional<Path> shown) {
    if (open.isEmpty()) {
      var lone = focusedLeaf().id();
      var empty = with(new Leaf(lone, List.of(), Optional.empty()), lone, drop);
      return new Synced(empty.equals(this) ? this : empty, Optional.empty());
    }
    var openSet = new HashSet<>(open);
    var before = focusedLeaf();
    boolean fresh =
        shown.isEmpty() || leaves().stream().noneMatch(l -> l.tabs().contains(shown.get()));
    boolean lost = before.shown().filter(s -> !openSet.contains(s)).isPresent() && !fresh;
    var trimmed =
        with(
                map(
                    root,
                    p -> {
                      if (!(p instanceof Leaf l)) {
                        return p;
                      }
                      var rest = l.tabs().stream().filter(openSet::contains).toList();
                      var kept =
                          l.shown()
                              .filter(rest::contains)
                              .or(() -> neighbour(l.tabs(), l.shown(), rest));
                      return rest.equals(l.tabs()) && kept.equals(l.shown())
                          ? l
                          : new Leaf(l.id(), rest, kept);
                    }),
                focused,
                drop)
            .collapse();
    var here = trimmed.focusedLeaf().tabs();
    var want =
        lost && !here.isEmpty() && shown.filter(here::contains).isEmpty()
            ? trimmed.focusedLeaf().shown().orElseThrow()
            : shown.filter(openSet::contains).orElse(open.getFirst());
    var showing = trimmed.show(trimmed.focusedLeaf().id(), want);
    var held = new HashSet<Path>();
    for (var l : showing.leaves()) {
      held.addAll(l.tabs());
    }
    var loose = open.stream().filter(f -> !held.contains(f)).toList();
    var all =
        loose.isEmpty()
            ? showing
            : with(
                replace(
                    showing.root(),
                    showing.focusedLeaf().id(),
                    l -> {
                      var tabs = new ArrayList<>(l.tabs());
                      tabs.addAll(loose);
                      return new Leaf(l.id(), tabs, l.shown());
                    }),
                showing.focused(),
                drop);
    var ordered =
        with(
            map(
                all.root(),
                p -> {
                  if (!(p instanceof Leaf l)) {
                    return p;
                  }
                  var tabs = inOrder(open, l.tabs());
                  return tabs.equals(l.tabs()) ? l : new Leaf(l.id(), tabs, l.shown());
                }),
            all.focusedLeaf().id(),
            drop);
    var out = ordered.equals(this) ? this : ordered;
    return new Synced(out, out.focusedLeaf().shown());
  }

  private static List<Path> inOrder(List<Path> open, List<Path> tabs) {
    if (tabs.size() <= 1) {
      return tabs;
    }
    var mine = new HashSet<>(tabs);
    var out = new ArrayList<Path>(tabs.size());
    for (var f : open) {
      if (mine.contains(f)) {
        out.add(f);
      }
    }
    return out;
  }

  /**
   * Empty leaves gone, their split's other side in its place, the focus kept or moved to the
   * nearest leaf.
   */
  private Panes collapse() {
    if (!(root instanceof Split)) {
      return this;
    }
    var kept = prune(root);
    var tree = kept.orElse(new Leaf(focused, List.of(), Optional.empty()));
    var next = with(tree, focused, drop);
    if (next.leaf(focused).isPresent()) {
      return next;
    }
    var lost = nearest(root, focused);
    return with(
        tree,
        lost.filter(id -> next.leaf(id).isPresent()).orElse(next.leaves().getFirst().id()),
        drop);
  }

  private static Optional<Pane> prune(Pane p) {
    return switch (p) {
      case Leaf l -> l.tabs().isEmpty() ? Optional.empty() : Optional.of(l);
      case Split s -> {
        var a = prune(s.first());
        var b = prune(s.second());
        yield a.isPresent() && b.isPresent()
            ? Optional.of(
                a.get() == s.first() && b.get() == s.second()
                    ? s
                    : new Split(s.id(), s.axis(), s.ratio(), a.get(), b.get()))
            : a.isPresent() ? a : b;
      }
    };
  }

  /** The first non-empty leaf of the side that is left when leaf {@code id} goes. */
  private static Optional<Integer> nearest(Pane p, int id) {
    if (!(p instanceof Split s)) {
      return Optional.empty();
    }
    if (s.first() instanceof Leaf l && l.id() == id) {
      return held(s.second(), false);
    }
    if (s.second() instanceof Leaf l && l.id() == id) {
      return held(s.first(), true);
    }
    return nearest(s.first(), id).or(() -> nearest(s.second(), id));
  }

  private static Optional<Integer> held(Pane p, boolean last) {
    var out = new ArrayList<Leaf>();
    collect(p, out);
    var order = last ? out.reversed() : out;
    return order.stream().filter(l -> !l.tabs().isEmpty()).map(Leaf::id).findFirst();
  }

  /**
   * The file that takes {@code gone}'s place in {@code before}: the next one still in {@code rest},
   * else the one before.
   */
  private static Optional<Path> neighbour(List<Path> before, Optional<Path> gone, List<Path> rest) {
    if (rest.isEmpty()) {
      return Optional.empty();
    }
    int at = gone.map(before::indexOf).orElse(-1);
    if (at < 0) {
      return Optional.of(rest.getFirst());
    }
    var left = new LinkedHashSet<>(rest);
    for (int i = at + 1; i < before.size(); i++) {
      if (left.contains(before.get(i))) {
        return Optional.of(before.get(i));
      }
    }
    for (int i = at - 1; i >= 0; i--) {
      if (left.contains(before.get(i))) {
        return Optional.of(before.get(i));
      }
    }
    return Optional.of(rest.getFirst());
  }

  private static List<Path> append(List<Path> list, Path x) {
    var out = new ArrayList<>(list);
    out.add(x);
    return out;
  }

  private static Pane replace(Pane p, int leaf, Function<Leaf, Pane> with) {
    return map(p, q -> q instanceof Leaf l && l.id() == leaf ? with.apply(l) : q);
  }

  /** {@code f} applied to every node, the children first; a node nothing changed under is kept. */
  private static Pane map(Pane p, UnaryOperator<Pane> f) {
    return switch (p) {
      case Leaf l -> f.apply(l);
      case Split s -> {
        var a = map(s.first(), f);
        var b = map(s.second(), f);
        yield f.apply(
            a == s.first() && b == s.second() ? s : new Split(s.id(), s.axis(), s.ratio(), a, b));
      }
    };
  }
}
