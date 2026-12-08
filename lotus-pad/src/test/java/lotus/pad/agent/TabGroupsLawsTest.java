package lotus.pad.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.kit.Hue;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The session tab strip's groups, derived from who started whom. */
class TabGroupsLawsTest {

  /**
   * Tabs, who started whom among them and a few closed sessions, and what the user did to the
   * groups.
   */
  record Strip(List<String> tabs, Map<String, Bots.Spawned> spawned, TabGroups.State state) {}

  @Provide
  Arbitrary<Strip> strips() {
    return Arbitraries.integers()
        .between(0, 9)
        .flatMap(n -> {
          var ids = new ArrayList<String>();
          for (int i = 1; i <= n + 2; i++) {
            ids.add("s" + i);
          }
          var parents = Arbitraries.integers().between(-1, n + 1).list().ofSize(n + 2);
          var open = Arbitraries.of(true, true, true, false).list().ofSize(n + 2);
          var order = Arbitraries.shuffle(ids);
          var marks = Arbitraries.integers().between(0, 3).list().ofSize(n + 2);
          var names = Arbitraries.of("Docs", "two words", "ünï").optional(0.3).list().ofSize(n + 2);
          var hues = Arbitraries.of(Hue.values()).optional(0.3).list().ofSize(n + 2);
          return Combinators.combine(parents, open, order, marks, names, hues)
              .as((ps, os, shuffled, ms, ns, hs) -> {
                var spawned = new HashMap<String, Bots.Spawned>();
                for (int i = 0; i < ids.size(); i++) {
                  int p = ps.get(i);
                  if (p >= 0 && p < i) { // an older session started it: no loops
                    spawned.put(ids.get(i), new Bots.Spawned(ids.get(p), "bot"));
                  }
                }
                var tabs = new ArrayList<String>();
                for (var id : shuffled) {
                  if (os.get(ids.indexOf(id))) {
                    tabs.add(id);
                  }
                }
                var collapsed = new HashSet<String>();
                var apart = new HashSet<String>();
                for (int i = 0; i < ids.size(); i++) {
                  if (ms.get(i) == 1) {
                    collapsed.add(ids.get(i));
                  } else if (ms.get(i) == 2) {
                    apart.add(ids.get(i));
                  }
                }
                var named = new HashMap<String, String>();
                var hued = new HashMap<String, Hue>();
                for (int i = 0; i < ids.size(); i++) {
                  var id = ids.get(i);
                  ns.get(i).ifPresent(x -> named.put(id, x));
                  hs.get(i).ifPresent(x -> hued.put(id, x));
                }
                return new Strip(
                    List.copyOf(tabs), spawned, new TabGroups.State(collapsed, apart, named, hued));
              });
        });
  }

  private static List<TabGroups.Segment> segments(Strip s) {
    return TabGroups.segments(s.tabs(), s.spawned(), s.state());
  }

  private static List<TabGroups.Group> groups(List<TabGroups.Segment> segments) {
    return segments.stream()
        .filter(x -> x instanceof TabGroups.Group)
        .map(TabGroups.Group.class::cast)
        .toList();
  }

  private static boolean contiguous(List<String> order, List<String> group) {
    int first = order.indexOf(group.getFirst());
    return first >= 0
        && first + group.size() <= order.size()
        && order.subList(first, first + group.size()).equals(group);
  }

  /** Law: every tab is in exactly one segment. */
  @Property
  void everyTabIsInExactlyOneSegment(@ForAll("strips") Strip s) {
    var flat = TabGroups.flat(segments(s));
    assertThat(flat).hasSize(s.tabs().size()).containsExactlyInAnyOrderElementsOf(s.tabs());
    assertThat(new HashSet<>(flat)).hasSize(flat.size());
  }

  /**
   * Law: a group's tabs are in tab order, and side by side once ordered; ordering twice is ordering
   * once.
   */
  @Property
  void aGroupsTabsAreContiguousAndInTabOrder(@ForAll("strips") Strip s) {
    for (var g : groups(segments(s))) {
      var positions = g.tabs().stream().map(s.tabs()::indexOf).toList();
      assertThat(positions).isSorted();
    }
    var ordered = TabGroups.ordered(s.tabs(), s.spawned(), s.state());
    for (var g : groups(TabGroups.segments(ordered, s.spawned(), s.state()))) {
      assertThat(contiguous(ordered, g.tabs())).as("%s in %s", g, ordered).isTrue();
    }
    assertThat(TabGroups.ordered(ordered, s.spawned(), s.state())).isEqualTo(ordered);
    assertThat(TabGroups.segments(ordered, s.spawned(), s.state())).isEqualTo(segments(s));
  }

  /** Law: collapsing a group then expanding it gives the state, and so the strip, back. */
  @Property
  void collapseThenExpandIsTheIdentity(@ForAll("strips") Strip s) {
    for (var g : groups(segments(s))) {
      var open = s.state().collapsed(g.root(), false);
      var back = open.collapsed(g.root(), true).collapsed(g.root(), false);
      assertThat(back).isEqualTo(open);
      assertThat(TabGroups.segments(s.tabs(), s.spawned(), back))
          .isEqualTo(TabGroups.segments(s.tabs(), s.spawned(), open));
    }
  }

  /**
   * Law: a folded group shows its root's tab when open and the shown session's, and hides the
   * others; together they are its tabs. Folding never hides the shown session's tab, whoever is
   * shown.
   */
  @Property
  void aFoldedGroupShowsItsRootAndTheShownTabOnly(
      @ForAll("strips") Strip s, @ForAll("shown") String current) {
    for (var g : groups(segments(s))) {
      var shown = new ArrayList<>(g.shown(current));
      shown.addAll(g.hidden(current));
      assertThat(shown).containsExactlyInAnyOrderElementsOf(g.tabs());
      if (g.tabs().contains(current)) {
        assertThat(g.shown(current)).contains(current);
      }
      if (g.collapsed()) {
        assertThat(g.shown(current)).allMatch(x -> x.equals(g.root()) || x.equals(current));
      } else {
        assertThat(g.hidden(current)).isEmpty();
      }
    }
  }

  @Provide
  Arbitrary<String> shown() {
    return Arbitraries.integers().between(1, 11).map(i -> "s" + i);
  }

  /**
   * Law: kept holds what the open sessions name of the state and nothing else; keeping everything
   * is the identity.
   */
  @Property
  void keptForgetsOnlyTheSessionsNotOpen(@ForAll("strips") Strip s) {
    var open = new HashSet<>(s.tabs());
    var kept = s.state().kept(open);
    var collapsed = new HashSet<>(s.state().collapsed());
    collapsed.retainAll(open);
    var apart = new HashSet<>(s.state().apart());
    apart.retainAll(open);
    assertThat(kept.collapsed()).isEqualTo(collapsed);
    assertThat(kept.apart()).isEqualTo(apart);
    var names = new HashMap<>(s.state().names());
    names.keySet().retainAll(open);
    var hues = new HashMap<>(s.state().hues());
    hues.keySet().retainAll(open);
    assertThat(kept.names()).isEqualTo(names);
    assertThat(kept.hues()).isEqualTo(hues);
    var all = new HashSet<>(s.state().collapsed());
    all.addAll(s.state().apart());
    all.addAll(s.state().names().keySet());
    all.addAll(s.state().hues().keySet());
    assertThat(s.state().kept(all)).isSameAs(s.state());
  }

  /**
   * Law: a session taken out of its group is a plain tab; one nobody started and who started none
   * is too.
   */
  @Property
  void aSessionApartIsAPlainTab(@ForAll("strips") Strip s) {
    var segs = segments(s);
    var started = new HashSet<String>();
    s.spawned().values().forEach(x -> started.add(x.parent()));
    for (var id : s.tabs()) {
      if (s.state().apart().contains(id) || !s.spawned().containsKey(id) && !started.contains(id)) {
        assertThat(segs).contains(new TabGroups.Plain(id));
      }
    }
  }

  /**
   * Law: a group's tabs are its root, open, and the open sessions whose line of starters leads to
   * it.
   */
  @Property
  void aGroupHoldsItsRootsLine(@ForAll("strips") Strip s) {
    for (var g : groups(segments(s))) {
      for (var id : g.tabs()) {
        assertThat(TabGroups.rootOf(id, s.spawned())).isEqualTo(g.root());
      }
      assertThat(g.tabs()).anyMatch(x -> !x.equals(g.root()));
    }
  }

  /**
   * Law: a child just opened at the end lands right after the last tab of its group, which stays
   * contiguous.
   */
  @Property
  void aNewChildLandsAtTheEndOfItsGroup(@ForAll("strips") Strip s, @ForAll("parents") int pick) {
    var tabs = TabGroups.ordered(s.tabs(), s.spawned(), s.state());
    if (tabs.isEmpty()) {
      return;
    }
    var parent = tabs.get(Math.floorMod(pick, tabs.size()));
    var child = "s99";
    var spawned = new HashMap<>(s.spawned());
    spawned.put(child, new Bots.Spawned(parent, "bot"));
    var appended = new ArrayList<>(tabs);
    appended.add(child);
    var placed = TabGroups.ordered(appended, spawned, s.state());
    var root = TabGroups.rootOf(child, spawned);
    var group =
        groups(TabGroups.segments(placed, spawned, s.state())).stream()
            .filter(g -> g.root().equals(root))
            .findFirst()
            .orElseThrow();
    assertThat(group.tabs().getLast()).isEqualTo(child);
    assertThat(contiguous(placed, group.tabs())).isTrue();
    var others = new ArrayList<>(placed);
    others.remove(child);
    assertThat(others).isEqualTo(tabs);
  }

  @Provide
  Arbitrary<Integer> parents() {
    return Arbitraries.integers().between(0, 20);
  }

  /** Law: dragging a tab keeps every tab in the group it was in, and the groups contiguous. */
  @Property
  void aDraggedTabStaysInItsGroup(
      @ForAll("strips") Strip s, @ForAll("parents") int which, @ForAll("parents") int to) {
    var tabs = TabGroups.ordered(s.tabs(), s.spawned(), s.state());
    if (tabs.isEmpty()) {
      return;
    }
    var id = tabs.get(which % tabs.size());
    var moved = TabGroups.movedTab(tabs, id, to, s.spawned(), s.state());
    assertThat(moved).containsExactlyInAnyOrderElementsOf(tabs);
    assertThat(TabGroups.ordered(moved, s.spawned(), s.state())).isEqualTo(moved);
    for (var x : tabs) {
      assertThat(TabGroups.groupOf(x, moved, s.spawned(), s.state()))
          .isEqualTo(TabGroups.groupOf(x, tabs, s.spawned(), s.state()));
    }
  }

  /**
   * Law: dragging a group's chip moves the whole group: its tabs stay together and in their order.
   */
  @Property
  void aDraggedGroupStaysWhole(
      @ForAll("strips") Strip s, @ForAll("parents") int which, @ForAll("parents") int onto) {
    var tabs = TabGroups.ordered(s.tabs(), s.spawned(), s.state());
    var gs = groups(TabGroups.segments(tabs, s.spawned(), s.state()));
    if (gs.isEmpty()) {
      return;
    }
    var g = gs.get(which % gs.size());
    var moved =
        TabGroups.movedGroup(tabs, g.root(), tabs.get(onto % tabs.size()), s.spawned(), s.state());
    assertThat(moved).containsExactlyInAnyOrderElementsOf(tabs);
    assertThat(contiguous(moved, g.tabs())).isTrue();
    assertThat(TabGroups.ordered(moved, s.spawned(), s.state())).isEqualTo(moved);
  }

  /** Law: a group's hue is the same for the same root, whatever else is open. */
  @Property
  void aGroupsHueIsStable(@ForAll("strips") Strip s) {
    var hues = List.of("blue", "magenta", "cyan", "green", "yellow", "red");
    for (var g : groups(segments(s))) {
      assertThat(TabGroups.hue(g.root(), hues))
          .isEqualTo(TabGroups.hue(new String(g.root()), hues));
    }
  }

  /**
   * Law: a group the user neither named nor coloured looks as it did before groups could be: its
   * root's title and its hashed hue.
   */
  @Property
  void anUnsetNameAndHueGiveTheDefaultLook(@ForAll("strips") Strip s) {
    var hues = List.of("blue", "magenta", "cyan", "green", "yellow", "red");
    for (var g : groups(segments(s))) {
      var plain = s.state().named(g.root(), "").hued(g.root(), Optional.empty());
      assertThat(TabGroups.title(plain, g.root(), "Root title")).isEqualTo("Root title");
      assertThat(TabGroups.hue(plain, g.root(), "key", hues, Hue::name))
          .isEqualTo(TabGroups.hue("key", hues));
    }
  }

  /**
   * Law: a name or hue set is the one shown; a blank name forgets it; naming and colouring touch no
   * fold, no session apart and no other group.
   */
  @Property
  void aGroupShowsTheNameAndHueItWasGiven(
      @ForAll("strips") Strip s, @ForAll("names") String name, @ForAll Hue hue) {
    for (var g : groups(segments(s))) {
      var r = g.root();
      var edited = s.state().named(r, name).hued(r, Optional.of(hue));
      var plain = name.replaceAll("\\s+", " ").strip();
      assertThat(TabGroups.title(edited, r, "Root")).isEqualTo(plain.isEmpty() ? "Root" : plain);
      assertThat(TabGroups.hue(edited, r, "key", List.of("a", "b"), Hue::name))
          .isEqualTo(hue.name());
      assertThat(edited.collapsed()).isEqualTo(s.state().collapsed());
      assertThat(edited.apart()).isEqualTo(s.state().apart());
      for (var other : groups(segments(s))) {
        if (!other.root().equals(r)) {
          assertThat(edited.name(other.root())).isEqualTo(s.state().name(other.root()));
          assertThat(edited.hue(other.root())).isEqualTo(s.state().hue(other.root()));
        }
      }
    }
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.oneOf(
        Arbitraries.of("", "  ", "Docs", " padded ", "two\nlines", "ünï 😀"),
        Arbitraries.strings().ofMaxLength(10));
  }

  /**
   * Law: giving up an edit brings back the name and hue from before it, and only those; giving up
   * none is the identity.
   */
  @Property
  void lookedGivesBackTheEditsBefore(
      @ForAll("strips") Strip s, @ForAll("names") String name, @ForAll Hue hue) {
    for (var g : groups(segments(s))) {
      var r = g.root();
      var before = s.state();
      var edited = before.named(r, name).hued(r, Optional.of(hue)).collapsed(r, true);
      var undone = edited.looked(r, before);
      assertThat(undone.name(r)).isEqualTo(before.name(r));
      assertThat(undone.hue(r)).isEqualTo(before.hue(r));
      assertThat(undone.collapsed(r)).isTrue();
      assertThat(before.looked(r, before)).isSameAs(before);
    }
  }

  /**
   * A root, its two children and a plain tab between: the children join the root, the plain tab
   * stays apart.
   */
  @Example
  void childrenJoinTheirRoot() {
    var spawned = Map.of("s3", new Bots.Spawned("s1", "b"), "s4", new Bots.Spawned("s1", "b"));
    var tabs = List.of("s1", "s2", "s3", "s4");
    assertThat(TabGroups.segments(tabs, spawned, TabGroups.State.EMPTY))
        .containsExactly(
            new TabGroups.Group("s1", List.of("s1", "s3", "s4"), false), new TabGroups.Plain("s2"));
    assertThat(TabGroups.ordered(tabs, spawned, TabGroups.State.EMPTY))
        .containsExactly("s1", "s3", "s4", "s2");
    var apart = new TabGroups.State(Set.of(), Set.of("s3", "s4"));
    assertThat(TabGroups.segments(tabs, spawned, apart))
        .containsExactly(
            new TabGroups.Plain("s1"),
            new TabGroups.Plain("s2"),
            new TabGroups.Plain("s3"),
            new TabGroups.Plain("s4"));
  }
}
