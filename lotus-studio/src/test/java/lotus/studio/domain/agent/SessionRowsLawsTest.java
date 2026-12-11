package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.studio.domain.agent.SessionRows.Filter;
import lotus.studio.domain.agent.SessionRows.Item;
import lotus.studio.domain.agent.SessionRows.Status;
import lotus.studio.domain.agent.SessionRows.Tree;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The sidebar's lists of sessions: order, nesting, filters, search and Needs you. */
class SessionRowsLawsTest {

  /**
   * Up to twelve sessions with distinct keys, each started by none or an earlier one, so no parent
   * chain loops.
   */
  @Provide
  Arbitrary<List<Item>> items() {
    return Arbitraries.integers()
        .between(0, 12)
        .flatMap(n -> {
          var titles = Arbitraries.of("Fix the build", "fix tests", "Docs", "RELEASE", "Refactor");
          var at = Arbitraries.longs().between(0, 20);
          var status = Arbitraries.of(Status.class);
          var pinned = Arbitraries.of(true, false, false);
          var parent = Arbitraries.integers().between(-1, Math.max(0, n - 1));
          var one = Combinators.combine(titles, at, status, pinned, parent).as(Raw::new);
          return one.list()
              .ofSize(n)
              .map(raws -> {
                var out = new ArrayList<Item>();
                for (int i = 0; i < raws.size(); i++) {
                  var r = raws.get(i);
                  var p =
                      r.parent() >= 0 && r.parent() < i
                          ? Optional.of("s" + r.parent())
                          : Optional.<String>empty();
                  out.add(new Item("s" + i, r.title(), r.at(), r.status(), r.pinned(), p));
                }
                return out;
              });
        });
  }

  private record Raw(String title, long at, Status status, boolean pinned, int parent) {}

  @Property
  void orderedIsAPermutation(@ForAll("items") List<Item> items) {
    assertThat(SessionRows.ordered(items)).containsExactlyInAnyOrderElementsOf(items);
  }

  @Property
  void pinsComeFirstThenNewest(@ForAll("items") List<Item> items) {
    var out = SessionRows.ordered(items);
    for (int i = 1; i < out.size(); i++) {
      var a = out.get(i - 1);
      var b = out.get(i);
      assertThat(!a.pinned() && b.pinned()).as("a pin after an unpinned").isFalse();
      if (a.pinned() == b.pinned()) {
        assertThat(a.at()).isGreaterThanOrEqualTo(b.at());
      }
    }
  }

  @Property
  void orderingTwiceIsOrderingOnce(@ForAll("items") List<Item> items) {
    var once = SessionRows.ordered(items);
    assertThat(SessionRows.ordered(once)).isEqualTo(once);
  }

  @Property
  void everySessionIsNestedExactlyOnce(@ForAll("items") List<Item> items) {
    assertThat(SessionRows.flat(SessionRows.nested(items)))
        .containsExactlyInAnyOrderElementsOf(items)
        .doesNotHaveDuplicates();
  }

  @Property
  void aSessionSitsUnderItsParentWhenListedElseAtTheTop(@ForAll("items") List<Item> items) {
    var keys = items.stream().map(Item::key).toList();
    var parentOf = new HashMap<String, String>();
    var top = new ArrayList<String>();
    for (var t : SessionRows.nested(items)) {
      top.add(t.item().key());
      walk(t, parentOf);
    }
    for (var i : items) {
      var p = i.parent().filter(keys::contains);
      if (p.isPresent()) {
        assertThat(parentOf.get(i.key())).isEqualTo(p.get());
      } else {
        assertThat(top).contains(i.key());
      }
    }
  }

  private static void walk(Tree t, HashMap<String, String> parentOf) {
    for (var c : t.children()) {
      parentOf.put(c.item().key(), t.item().key());
      walk(c, parentOf);
    }
  }

  @Property
  void nestingKeepsTheOrderAmongSiblings(@ForAll("items") List<Item> items) {
    var ordered = SessionRows.ordered(items);
    var trees = SessionRows.nested(ordered);
    assertThat(trees.stream().map(t -> ordered.indexOf(t.item())).toList()).isSorted();
    for (var t : trees) {
      siblingsSorted(t, ordered);
    }
  }

  private static void siblingsSorted(Tree t, List<Item> ordered) {
    assertThat(t.children().stream().map(c -> ordered.indexOf(c.item())).toList()).isSorted();
    t.children().forEach(c -> siblingsSorted(c, ordered));
  }

  @Property
  void aLoopingParentChainStillListsEachOnce(@ForAll("items") List<Item> items) {
    if (items.size() < 2) {
      return;
    }
    var looped = new ArrayList<>(items);
    var first = looped.getFirst();
    looped.set(
        0,
        new Item(
            first.key(),
            first.title(),
            first.at(),
            first.status(),
            first.pinned(),
            Optional.of(looped.getLast().key())));
    assertThat(SessionRows.flat(SessionRows.nested(looped)))
        .containsExactlyInAnyOrderElementsOf(looped)
        .doesNotHaveDuplicates();
  }

  @Property
  void aRunningCountCountsTheRunningBelow(@ForAll("items") List<Item> items) {
    for (var t : SessionRows.nested(items)) {
      long below =
          SessionRows.flat(t.children()).stream().filter(i -> i.status() == Status.RUNNING).count();
      assertThat(t.running()).isEqualTo((int) below);
    }
  }

  @Property
  void eachFilterIsASubListOfAll(@ForAll("items") List<Item> items, @ForAll Filter filter) {
    var kept = SessionRows.filtered(items, filter);
    assertThat(isSubList(kept, items)).isTrue();
    assertThat(kept).allMatch(filter::keeps);
    assertThat(items.stream().filter(filter::keeps).toList()).isEqualTo(kept);
  }

  @Property
  void allIsTheIdentity(@ForAll("items") List<Item> items) {
    assertThat(SessionRows.filtered(items, Filter.ALL)).isEqualTo(items);
  }

  @Property
  void needsMeIsExactlyTheWaiting(@ForAll("items") List<Item> items) {
    assertThat(SessionRows.filtered(items, Filter.NEEDS_ME))
        .isEqualTo(items.stream().filter(i -> i.status() == Status.WAITING).toList());
  }

  @Property
  void filteringTwiceIsFilteringOnce(@ForAll("items") List<Item> items, @ForAll Filter filter) {
    var once = SessionRows.filtered(items, filter);
    assertThat(SessionRows.filtered(once, filter)).isEqualTo(once);
  }

  @Property
  void anEmptyQueryIsTheIdentity(
      @ForAll("items") List<Item> items, @ForAll("blanks") String blank) {
    assertThat(SessionRows.searched(items, blank)).isEqualTo(items);
  }

  @Provide
  Arbitrary<String> blanks() {
    return Arbitraries.of("", " ", "  ", "\t");
  }

  @Provide
  Arbitrary<String> queries() {
    return Arbitraries.of("fix", "FIX", "Fix", "docs", "re", "Release", "zzz", "the b");
  }

  @Property
  void searchIgnoresCase(@ForAll("items") List<Item> items, @ForAll("queries") String q) {
    var lower = SessionRows.searched(items, q.toLowerCase(Locale.ROOT));
    assertThat(SessionRows.searched(items, q.toUpperCase(Locale.ROOT))).isEqualTo(lower);
    assertThat(SessionRows.searched(items, q)).isEqualTo(lower);
  }

  @Property
  void searchKeepsExactlyTheTitlesHoldingTheQuery(
      @ForAll("items") List<Item> items, @ForAll("queries") String q) {
    var kept = SessionRows.searched(items, q);
    assertThat(isSubList(kept, items)).isTrue();
    var needle = q.toLowerCase(Locale.ROOT);
    assertThat(kept)
        .isEqualTo(
            items.stream()
                .filter(i -> i.title().toLowerCase(Locale.ROOT).contains(needle))
                .toList());
  }

  @Property
  void needsYouIsTheWaitingNewestFirst(@ForAll("items") List<Item> items) {
    var out = SessionRows.needsYou(items);
    assertThat(out)
        .containsExactlyInAnyOrderElementsOf(
            items.stream().filter(i -> i.status() == Status.WAITING).toList());
    for (int i = 1; i < out.size(); i++) {
      assertThat(out.get(i - 1).at()).isGreaterThanOrEqualTo(out.get(i).at());
    }
  }

  @Example
  void aChildFollowsItsParentWhenThePinnedComeFirst() {
    var parent = new Item("a", "Ship", 5, Status.IDLE, false, Optional.empty());
    var child = new Item("b", "Review", 9, Status.RUNNING, false, Optional.of("a"));
    var pinned = new Item("c", "Notes", 1, Status.IDLE, true, Optional.empty());
    var trees = SessionRows.nested(SessionRows.ordered(List.of(parent, child, pinned)));
    assertThat(trees).extracting(t -> t.item().key()).containsExactly("c", "a");
    assertThat(trees.get(1).children()).extracting(t -> t.item().key()).containsExactly("b");
    assertThat(trees.get(1).running()).isEqualTo(1);
  }

  private static boolean isSubList(List<Item> part, List<Item> whole) {
    int j = 0;
    for (var x : whole) {
      if (j < part.size() && part.get(j).equals(x)) {
        j++;
      }
    }
    return j == part.size();
  }
}
