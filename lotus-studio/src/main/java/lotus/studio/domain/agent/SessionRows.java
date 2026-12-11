package lotus.studio.domain.agent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What the Agent view's sidebar lists of a project's sessions (ADR 0124): which ones, in which
 * order, and which under which. Values and pure functions.
 *
 * <p>Laws ({@code SessionRowsLawsTest}): {@link #ordered} is a permutation that puts every pinned
 * session before every other, each part newest first; {@link #nested} holds every session exactly
 * once, under its parent when the parent is listed, else at the top, and keeps the order of {@link
 * #ordered} among siblings; every {@link #filtered} list is a sub-list of the whole, {@link
 * Filter#ALL} is the identity and {@link Filter#NEEDS_ME} keeps exactly the waiting sessions;
 * {@link #searched} is a case-insensitive sub-list, the identity for a blank query; {@link
 * #needsYou} is the waiting sessions, newest first.
 */
public final class SessionRows {

  private SessionRows() {}

  /** How a session stands, as its row's mark shows it. */
  public enum Status {
    /** Nothing to show: idle, its last reply seen. */
    IDLE,
    /** Its agent works: a spinner. */
    RUNNING,
    /** It waits for an approval or an answer: an amber dot. */
    WAITING,
    /** It has a reply the user has not seen: an accent dot. */
    UNSEEN
  }

  /** The sidebar's filter menu. */
  public enum Filter {
    ALL("All"),
    RUNNING("Running"),
    NEEDS_ME("Needs me"),
    PINNED("Pinned");

    private final String label;

    Filter(String label) {
      this.label = label;
    }

    /** What the menu calls it. */
    public String label() {
      return label;
    }

    /** Whether {@code item} passes. */
    public boolean keeps(Item item) {
      return switch (this) {
        case ALL -> true;
        case RUNNING -> item.status() == Status.RUNNING;
        case NEEDS_ME -> item.status() == Status.WAITING;
        case PINNED -> item.pinned();
      };
    }
  }

  /**
   * One session of a project.
   *
   * @param key what tells it apart among the project's sessions
   * @param title its title
   * @param at when it was last written (milliseconds since 1970); larger is newer
   * @param status how it stands
   * @param pinned the user pinned it
   * @param parent the key of the session that started it, if one did
   */
  public record Item(
      String key, String title, long at, Status status, boolean pinned, Optional<String> parent) {
    public Item {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(status, "status");
      Objects.requireNonNull(parent, "parent");
    }
  }

  /** A session and those it started that are listed, each a tree of its own. */
  public record Tree(Item item, List<Tree> children) {
    public Tree {
      Objects.requireNonNull(item, "item");
      children = List.copyOf(children);
    }

    /** How many sessions in this tree, itself excluded, run now. */
    public int running() {
      int n = 0;
      for (var c : children) {
        n += (c.item().status() == Status.RUNNING ? 1 : 0) + c.running();
      }
      return n;
    }
  }

  private static final Comparator<Item> ORDER =
      Comparator.comparing((Item i) -> !i.pinned())
          .thenComparing(Comparator.comparingLong(Item::at).reversed());

  /** {@code items} with the pinned ones first, each part newest first; stable among equals. */
  public static List<Item> ordered(List<Item> items) {
    var out = new ArrayList<>(items);
    out.sort(ORDER);
    return List.copyOf(out);
  }

  /** The items {@code filter} keeps, in their order. */
  public static List<Item> filtered(List<Item> items, Filter filter) {
    if (filter == Filter.ALL) {
      return items;
    }
    var out = new ArrayList<Item>();
    for (var i : items) {
      if (filter.keeps(i)) {
        out.add(i);
      }
    }
    return List.copyOf(out);
  }

  /** The items whose title holds {@code query}, ignoring case; all of them for a blank query. */
  public static List<Item> searched(List<Item> items, String query) {
    var q = query.strip().toLowerCase(Locale.ROOT);
    if (q.isEmpty()) {
      return items;
    }
    var out = new ArrayList<Item>();
    for (var i : items) {
      if (i.title().toLowerCase(Locale.ROOT).contains(q)) {
        out.add(i);
      }
    }
    return List.copyOf(out);
  }

  /**
   * {@code items} as trees: each under its parent when the parent is among them, else at the top,
   * in the order given. A parent chain that loops puts the item met first at the top.
   */
  public static List<Tree> nested(List<Item> items) {
    var keys = new HashSet<String>();
    var byKey = new HashMap<String, Item>();
    for (var i : items) {
      keys.add(i.key());
      byKey.putIfAbsent(i.key(), i);
    }
    var children = new HashMap<String, List<Item>>();
    var top = new ArrayList<Item>();
    for (var i : items) {
      var p = i.parent().filter(keys::contains).filter(x -> !x.equals(i.key()));
      if (p.isPresent() && !loops(i, byKey)) {
        children.computeIfAbsent(p.get(), x -> new ArrayList<>()).add(i);
      } else {
        top.add(i);
      }
    }
    var out = new ArrayList<Tree>(top.size());
    for (var i : top) {
      out.add(tree(i, children, new HashSet<>()));
    }
    return List.copyOf(out);
  }

  private static Tree tree(Item item, Map<String, List<Item>> children, Set<String> on) {
    on.add(item.key());
    var kids = new ArrayList<Tree>();
    for (var c : children.getOrDefault(item.key(), List.of())) {
      if (!on.contains(c.key())) {
        kids.add(tree(c, children, on));
      }
    }
    return new Tree(item, kids);
  }

  /** Whether following {@code item}'s parents among those listed comes back to it. */
  private static boolean loops(Item item, Map<String, Item> byKey) {
    var seen = new HashSet<String>();
    var at = item;
    while (true) {
      if (!seen.add(at.key())) {
        return true;
      }
      var p = at.parent().filter(byKey::containsKey);
      if (p.isEmpty()) {
        return false;
      }
      at = byKey.get(p.get());
    }
  }

  /** Every item of {@code trees}, depth first, parents before their children. */
  public static List<Item> flat(List<Tree> trees) {
    var out = new ArrayList<Item>();
    for (var t : trees) {
      out.add(t.item());
      out.addAll(flat(t.children()));
    }
    return out;
  }

  /** The waiting items, newest first. */
  public static List<Item> needsYou(List<Item> items) {
    var out = new ArrayList<Item>();
    for (var i : items) {
      if (i.status() == Status.WAITING) {
        out.add(i);
      }
    }
    out.sort(Comparator.comparingLong(Item::at).reversed());
    return List.copyOf(out);
  }
}
