package lotus.pad.agent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lotus.kit.Hue;

/**
 * Session tab groups, derived from who started whom ({@link Bots.Spawned}): a session another
 * started joins the group of its root ancestor, and a root with one grouped tab or more heads a
 * group. Nobody makes a group by hand; the user only folds one ({@link State#collapsed}), takes
 * sessions out of theirs ({@link State#apart}), or names and colours one ({@link State#names},
 * {@link State#hues}). Values and pure functions.
 *
 * <p>Laws ({@code TabGroupsLawsTest}): every tab is in exactly one segment; a group's tabs are
 * contiguous and in tab order; {@link #ordered} is a permutation of the tabs and ordering twice is
 * ordering once; collapsing then expanding a group gives the state back; folding never hides the
 * shown session's tab; a session apart from its group is a plain tab; a new child placed by {@link
 * #ordered} lands right after the last tab of its group, which stays contiguous; {@link #movedTab}
 * keeps every tab in its group and {@link #movedGroup} keeps the group whole; a group the user
 * neither named nor coloured is labelled by its root's title and coloured by the hash of its key,
 * as before ({@link #title}, {@link #hue(State, String, String, List, Function)}).
 */
public final class TabGroups {

  private TabGroups() {}

  /**
   * What the user did to the groups.
   *
   * @param collapsed the roots of the groups folded to their chip and root tab
   * @param apart the sessions taken out of their group (Ungroup, Remove from Group)
   * @param names the name the user gave a group, by its root; none means the root's title
   * @param hues the colour the user gave a group, by its root; none means the hashed one
   */
  public record State(
      Set<String> collapsed, Set<String> apart, Map<String, String> names, Map<String, Hue> hues) {
    public static final State EMPTY = new State(Set.of(), Set.of(), Map.of(), Map.of());

    public State {
      collapsed = Set.copyOf(collapsed);
      apart = Set.copyOf(apart);
      names = Map.copyOf(names);
      hues = Map.copyOf(hues);
      for (var name : names.values()) {
        if (name.isBlank() || !name.equals(name.strip()) || name.contains("\n")) {
          throw new IllegalArgumentException("not a group's name: " + name);
        }
      }
    }

    /** Folded and apart only: no group named or coloured. */
    public State(Set<String> collapsed, Set<String> apart) {
      this(collapsed, apart, Map.of(), Map.of());
    }

    public boolean collapsed(String root) {
      return collapsed.contains(root);
    }

    /** The group headed by {@code root} folded ({@code true}) or open. */
    public State collapsed(String root, boolean on) {
      if (on == collapsed.contains(root)) {
        return this;
      }
      var set = new HashSet<>(collapsed);
      if (on) {
        set.add(root);
      } else {
        set.remove(root);
      }
      return new State(set, apart, names, hues);
    }

    /** {@code ids} out of their groups from now on. */
    public State apart(Collection<String> ids) {
      if (apart.containsAll(ids)) {
        return this;
      }
      var set = new HashSet<>(apart);
      set.addAll(ids);
      return new State(collapsed, set, names, hues);
    }

    /** The name the user gave the group headed by {@code root}. */
    public Optional<String> name(String root) {
      return Optional.ofNullable(names.get(root));
    }

    /**
     * The group headed by {@code root} named {@code name}, on one line and stripped; a blank name
     * forgets it, so the group is labelled by its root's title again.
     */
    public State named(String root, String name) {
      var plain = name.replaceAll("\\s+", " ").strip();
      var map = new HashMap<>(names);
      if (plain.isEmpty()) {
        map.remove(root);
      } else {
        map.put(root, plain);
      }
      return map.equals(names) ? this : new State(collapsed, apart, map, hues);
    }

    /** The colour the user gave the group headed by {@code root}. */
    public Optional<Hue> hue(String root) {
      return Optional.ofNullable(hues.get(root));
    }

    /** The group headed by {@code root} coloured {@code hue}, or by its hash again when empty. */
    public State hued(String root, Optional<Hue> hue) {
      var map = new HashMap<>(hues);
      hue.ifPresentOrElse(h -> map.put(root, h), () -> map.remove(root));
      return map.equals(hues) ? this : new State(collapsed, apart, names, map);
    }

    /**
     * These with the name and colour of the group headed by {@code root} as they are in {@code
     * before}: an edit given up. Law: {@code s.looked(r, s)} is {@code s}.
     */
    public State looked(String root, State before) {
      return named(root, before.name(root).orElse("")).hued(root, before.hue(root));
    }

    /**
     * What is kept of these for the sessions {@code open} names: the others are forgotten. Laws: it
     * holds only what {@code open} names, all of it that is here, and keeping what every session
     * here names gives these back.
     */
    public State kept(Collection<String> open) {
      var c = new HashSet<>(collapsed);
      c.retainAll(open);
      var a = new HashSet<>(apart);
      a.retainAll(open);
      var n = new HashMap<>(names);
      n.keySet().retainAll(open);
      var h = new HashMap<>(hues);
      h.keySet().retainAll(open);
      return c.size() == collapsed.size()
              && a.size() == apart.size()
              && n.size() == names.size()
              && h.size() == hues.size()
          ? this
          : new State(c, a, n, h);
    }
  }

  /** A stretch of the tab strip. */
  public sealed interface Segment permits Plain, Group {}

  /** A tab in no group. */
  public record Plain(String id) implements Segment {
    public Plain {
      Objects.requireNonNull(id, "id");
    }
  }

  /**
   * A group: its root's id (which names and colours it, open as a tab or not), its tabs in tab
   * order and whether it is folded.
   */
  public record Group(String root, List<String> tabs, boolean collapsed) implements Segment {
    public Group {
      Objects.requireNonNull(root, "root");
      tabs = List.copyOf(tabs);
      if (tabs.isEmpty()) {
        throw new IllegalArgumentException("a group has a tab");
      }
    }

    /**
     * The tabs the strip shows while session {@code current} is shown: all of them, or while folded
     * only the root's and {@code current}'s, so folding never hides the shown session.
     */
    public List<String> shown(String current) {
      if (!collapsed) {
        return tabs;
      }
      var out = new ArrayList<String>(2);
      for (var id : tabs) {
        if (id.equals(root) || id.equals(current)) {
          out.add(id);
        }
      }
      return out;
    }

    /** The tabs folded away while session {@code current} is shown. */
    public List<String> hidden(String current) {
      if (!collapsed) {
        return List.of();
      }
      var out = new ArrayList<String>(tabs.size());
      for (var id : tabs) {
        if (!id.equals(root) && !id.equals(current)) {
          out.add(id);
        }
      }
      return out;
    }
  }

  /**
   * The session at the top of {@code id}'s line of starters: {@code id} itself when nobody started
   * it.
   */
  public static String rootOf(String id, Map<String, Bots.Spawned> spawned) {
    var at = id;
    for (int hops = 0; hops <= spawned.size(); hops++) {
      var up = spawned.get(at);
      if (up == null) {
        return at;
      }
      at = up.parent();
    }
    return at;
  }

  /** The root of the group tab {@code id} is in among {@code tabs}, if it is in one. */
  public static Optional<String> groupOf(
      String id, List<String> tabs, Map<String, Bots.Spawned> spawned, State s) {
    for (var seg : segments(tabs, spawned, s)) {
      if (seg instanceof Group g && g.tabs().contains(id)) {
        return Optional.of(g.root());
      }
    }
    return Optional.empty();
  }

  /**
   * The tab strip: {@code tabs} cut into plain tabs and groups. A group stands where its first tab
   * is and holds every tab of it in tab order. Linear in the tabs.
   */
  public static List<Segment> segments(
      List<String> tabs, Map<String, Bots.Spawned> spawned, State s) {
    if (spawned.isEmpty()) {
      var out = new ArrayList<Segment>(tabs.size());
      for (var id : tabs) {
        out.add(new Plain(id));
      }
      return out;
    }
    var keyOf = new HashMap<String, String>();
    var heads = new HashSet<String>();
    for (var id : tabs) {
      if (spawned.containsKey(id) && !s.apart().contains(id)) {
        var root = rootOf(id, spawned);
        if (!root.equals(id)) {
          keyOf.put(id, root);
          heads.add(root);
        }
      }
    }
    for (var id : tabs) {
      if (heads.contains(id) && !keyOf.containsKey(id) && !s.apart().contains(id)) {
        keyOf.put(id, id);
      }
    }
    var members = new LinkedHashMap<String, List<String>>();
    for (var id : tabs) {
      var key = keyOf.get(id);
      if (key != null) {
        members.computeIfAbsent(key, x -> new ArrayList<>()).add(id);
      }
    }
    var out = new ArrayList<Segment>();
    var placed = new HashSet<String>();
    for (var id : tabs) {
      var key = keyOf.get(id);
      if (key == null) {
        out.add(new Plain(id));
      } else if (placed.add(key)) {
        out.add(new Group(key, members.get(key), s.collapsed(key)));
      }
    }
    return out;
  }

  /** The tabs of {@code segments} in strip order. */
  static List<String> flat(List<Segment> segments) {
    var out = new ArrayList<String>();
    for (var seg : segments) {
      switch (seg) {
        case Plain p -> out.add(p.id());
        case Group g -> out.addAll(g.tabs());
      }
    }
    return out;
  }

  /**
   * {@code tabs} with each group's tabs side by side where its first stands: a tab just opened at
   * the end lands right after the last of its group. {@code tabs} itself when it already is.
   */
  public static List<String> ordered(
      List<String> tabs, Map<String, Bots.Spawned> spawned, State s) {
    var flat = flat(segments(tabs, spawned, s));
    return flat.equals(tabs) ? tabs : List.copyOf(flat);
  }

  /**
   * Tab {@code id} dragged to place {@code to}, then kept in its group: a drop past the group's
   * edge lands at that edge, and a plain tab dropped inside a group lands after it.
   */
  public static List<String> movedTab(
      List<String> tabs, String id, int to, Map<String, Bots.Spawned> spawned, State s) {
    int from = tabs.indexOf(id);
    if (from < 0) {
      return tabs;
    }
    var list = new ArrayList<>(tabs);
    list.remove(from);
    list.add(Math.clamp(to, 0, list.size()), id);
    var group = groupOf(id, tabs, spawned, s);
    if (group.isPresent()) {
      var seg =
          segments(tabs, spawned, s).stream()
              .filter(x -> x instanceof Group g && g.root().equals(group.get()))
              .map(Group.class::cast)
              .findFirst()
              .orElseThrow();
      var order = new ArrayList<>(seg.tabs());
      order.remove(id);
      int within = 0;
      for (int i = 0; i < list.size() && !list.get(i).equals(id); i++) {
        if (order.contains(list.get(i))) {
          within++;
        }
      }
      order.add(within, id);
      var rest = new ArrayList<String>();
      boolean done = false;
      for (var x : tabs) {
        if (seg.tabs().contains(x)) {
          if (!done) {
            rest.addAll(order);
            done = true;
          }
        } else {
          rest.add(x);
        }
      }
      return ordered(rest, spawned, s);
    }
    return ordered(list, spawned, s);
  }

  /**
   * The group headed by {@code root} dragged onto tab {@code onto}: the whole group takes its place
   * beside the segment {@code onto} is in, after it when the group came from its left, before it
   * otherwise.
   */
  public static List<String> movedGroup(
      List<String> tabs, String root, String onto, Map<String, Bots.Spawned> spawned, State s) {
    var segs = segments(tabs, spawned, s);
    int from = -1;
    int target = -1;
    for (int i = 0; i < segs.size(); i++) {
      var seg = segs.get(i);
      if (seg instanceof Group g && g.root().equals(root)) {
        from = i;
      }
      if (seg instanceof Plain p ? p.id().equals(onto) : ((Group) seg).tabs().contains(onto)) {
        target = i;
      }
    }
    if (from < 0 || target < 0 || from == target) {
      return tabs;
    }
    var list = new ArrayList<>(segs);
    var moving = list.remove(from);
    list.add(target, moving);
    return List.copyOf(flat(list));
  }

  /**
   * The colour of the group headed by {@code root}: one of {@code hues}, the same for the same root
   * every run.
   */
  public static <C> C hue(String root, List<C> hues) {
    return hues.get(Math.floorMod(root.hashCode(), hues.size()));
  }

  /**
   * The colour of the group headed by {@code root}: the one the user gave it, through {@code
   * named}, else one of {@code hues} picked by the hash of {@code key} as {@link #hue(String,
   * List)} picks it.
   */
  public static <C> C hue(State s, String root, String key, List<C> hues, Function<Hue, C> named) {
    return s.hue(root).map(named).orElseGet(() -> hue(key, hues));
  }

  /** The name of the group headed by {@code root}: the user's, else its root's {@code title}. */
  public static String title(State s, String root, String title) {
    return s.name(root).orElse(title);
  }

  /** A group's chip label: the root's title cut to {@code longest} characters. */
  public static String label(String title, int longest) {
    var plain = title.strip();
    return plain.codePointCount(0, plain.length()) > longest
        ? plain.substring(0, plain.offsetByCodePoints(0, longest - 1)) + "…"
        : plain;
  }
}
