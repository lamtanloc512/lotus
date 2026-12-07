package lotus.pad;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Session tab groups, derived from who started whom ({@link Bots.Spawned}): a session another started joins the group
 * of its root ancestor, and a root with one grouped tab or more heads a group. Nobody makes a group by hand; the user
 * only folds one ({@link State#collapsed}) or takes sessions out of theirs ({@link State#apart}). Values and pure
 * functions.
 *
 * <p>Laws ({@code TabGroupsLawsTest}): every tab is in exactly one segment; a group's tabs are contiguous and in tab
 * order; {@link #ordered} is a permutation of the tabs and ordering twice is ordering once; collapsing then expanding
 * a group gives the state back; folding never hides the shown session's tab; a session apart from its group is a
 * plain tab; a new child placed by {@link #ordered} lands right after the last tab of its group, which stays
 * contiguous; {@link #movedTab} keeps every tab in its group and {@link #movedGroup} keeps the group whole.
 */
final class TabGroups {

    private TabGroups() {
    }

    /**
     * What the user did to the groups.
     *
     * @param collapsed the roots of the groups folded to their chip and root tab
     * @param apart     the sessions taken out of their group (Ungroup, Remove from Group)
     */
    record State(Set<String> collapsed, Set<String> apart) {
        static final State EMPTY = new State(Set.of(), Set.of());

        State {
            collapsed = Set.copyOf(collapsed);
            apart = Set.copyOf(apart);
        }

        boolean collapsed(String root) {
            return collapsed.contains(root);
        }

        /** The group headed by {@code root} folded ({@code true}) or open. */
        State collapsed(String root, boolean on) {
            if (on == collapsed.contains(root)) {
                return this;
            }
            var set = new HashSet<>(collapsed);
            if (on) {
                set.add(root);
            } else {
                set.remove(root);
            }
            return new State(set, apart);
        }

        /** {@code ids} out of their groups from now on. */
        State apart(java.util.Collection<String> ids) {
            if (apart.containsAll(ids)) {
                return this;
            }
            var set = new HashSet<>(apart);
            set.addAll(ids);
            return new State(collapsed, set);
        }

        /**
         * What is kept of these for the sessions {@code open} names: the others are forgotten. Laws: it holds only what
         * {@code open} names, all of it that is here, and keeping what every session here names gives these back.
         */
        State kept(java.util.Collection<String> open) {
            var c = new HashSet<>(collapsed);
            c.retainAll(open);
            var a = new HashSet<>(apart);
            a.retainAll(open);
            return c.size() == collapsed.size() && a.size() == apart.size() ? this : new State(c, a);
        }
    }

    /** A stretch of the tab strip. */
    sealed interface Segment permits Plain, Group {
    }

    /** A tab in no group. */
    record Plain(String id) implements Segment {
        Plain {
            Objects.requireNonNull(id, "id");
        }
    }

    /**
     * A group: its root's id (which names and colours it, open as a tab or not), its tabs in tab order and whether it
     * is folded.
     */
    record Group(String root, List<String> tabs, boolean collapsed) implements Segment {
        Group {
            Objects.requireNonNull(root, "root");
            tabs = List.copyOf(tabs);
            if (tabs.isEmpty()) {
                throw new IllegalArgumentException("a group has a tab");
            }
        }

        /**
         * The tabs the strip shows while session {@code current} is shown: all of them, or while folded only the
         * root's and {@code current}'s, so folding never hides the shown session.
         */
        List<String> shown(String current) {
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
        List<String> hidden(String current) {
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

    /** The session at the top of {@code id}'s line of starters: {@code id} itself when nobody started it. */
    static String rootOf(String id, Map<String, Bots.Spawned> spawned) {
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
    static Optional<String> groupOf(String id, List<String> tabs, Map<String, Bots.Spawned> spawned, State s) {
        for (var seg : segments(tabs, spawned, s)) {
            if (seg instanceof Group g && g.tabs().contains(id)) {
                return Optional.of(g.root());
            }
        }
        return Optional.empty();
    }

    /**
     * The tab strip: {@code tabs} cut into plain tabs and groups. A group stands where its first tab is and holds
     * every tab of it in tab order. Linear in the tabs.
     */
    static List<Segment> segments(List<String> tabs, Map<String, Bots.Spawned> spawned, State s) {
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
     * {@code tabs} with each group's tabs side by side where its first stands: a tab just opened at the end lands
     * right after the last of its group. {@code tabs} itself when it already is.
     */
    static List<String> ordered(List<String> tabs, Map<String, Bots.Spawned> spawned, State s) {
        var flat = flat(segments(tabs, spawned, s));
        return flat.equals(tabs) ? tabs : List.copyOf(flat);
    }

    /**
     * Tab {@code id} dragged to place {@code to}, then kept in its group: a drop past the group's edge lands at that
     * edge, and a plain tab dropped inside a group lands after it.
     */
    static List<String> movedTab(List<String> tabs, String id, int to, Map<String, Bots.Spawned> spawned, State s) {
        int from = tabs.indexOf(id);
        if (from < 0) {
            return tabs;
        }
        var list = new ArrayList<>(tabs);
        list.remove(from);
        list.add(Math.clamp(to, 0, list.size()), id);
        var group = groupOf(id, tabs, spawned, s);
        if (group.isPresent()) {
            var seg = segments(tabs, spawned, s).stream().filter(x -> x instanceof Group g && g.root().equals(group.get()))
                    .map(Group.class::cast).findFirst().orElseThrow();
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
     * The group headed by {@code root} dragged onto tab {@code onto}: the whole group takes its place beside the
     * segment {@code onto} is in, after it when the group came from its left, before it otherwise.
     */
    static List<String> movedGroup(List<String> tabs, String root, String onto, Map<String, Bots.Spawned> spawned,
                                   State s) {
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

    /** The colour of the group headed by {@code root}: one of {@code hues}, the same for the same root every run. */
    static <C> C hue(String root, List<C> hues) {
        return hues.get(Math.floorMod(root.hashCode(), hues.size()));
    }

    /** A group's chip label: the root's title cut to {@code longest} characters. */
    static String label(String title, int longest) {
        var plain = title.strip();
        return plain.codePointCount(0, plain.length()) > longest
                ? plain.substring(0, plain.offsetByCodePoints(0, longest - 1)) + "…" : plain;
    }
}
