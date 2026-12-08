package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import lotus.api.Anchor;
import lotus.git.Git;
import lotus.kit.Icons;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of the title bar pickers' filter, of the rows a picker shows, and of what counts as a
 * dirty tree for a switch of branches.
 */
class TitlePickersLawsTest {

  private static final Function<String, String> SELF = Function.identity();

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.strings().withChars("abcAB-/ .").ofMaxLength(10).list().ofMaxSize(12);
  }

  @Provide
  Arbitrary<String> typed() {
    return Arbitraries.strings().withChars("abcAB-/ .").ofMaxLength(5);
  }

  @Property
  void noWordsKeepsEveryItemInOrder(@ForAll("names") List<String> items) {
    assertThat(TitlePickers.filter(items, SELF, "")).isEqualTo(items);
    assertThat(TitlePickers.filter(items, SELF, "   ")).isEqualTo(items);
  }

  @Property
  void whatIsKeptIsASubsequenceWhoseNamesHoldEveryWord(
      @ForAll("names") List<String> items, @ForAll("typed") String typed) {
    var kept = TitlePickers.filter(items, SELF, typed);
    int at = 0;
    for (var k : kept) {
      while (at < items.size() && !items.get(at).equals(k)) {
        at++;
      }
      assertThat(at).as("kept in order").isLessThan(items.size());
      at++;
      var name = k.toLowerCase(Locale.ROOT);
      for (var w : typed.strip().toLowerCase(Locale.ROOT).split("\\s+")) {
        assertThat(name).contains(w);
      }
    }
  }

  @Property
  void typingMoreNeverBringsAnItemBack(
      @ForAll("names") List<String> items,
      @ForAll("typed") String typed,
      @ForAll("typed") String more) {
    var narrow = TitlePickers.filter(items, SELF, typed + more);
    var wide = TitlePickers.filter(items, SELF, typed);
    assertThat(wide).containsAll(narrow);
  }

  @Property
  void anItemsOwnNameKeepsIt(@ForAll("names") List<String> items) {
    for (var i : items) {
      assertThat(TitlePickers.filter(items, SELF, i)).contains(i);
    }
  }

  @Property
  void theActionsAreAlwaysLastWhateverIsTyped(
      @ForAll("names") List<String> names, @ForAll("typed") String typed) {
    var items = new ArrayList<TitlePickers.Item>();
    for (var n : names) {
      items.add(new TitlePickers.Branch(n, "", false, Optional.empty()));
    }
    var action = new TitlePickers.Action("Create Branch…", Icons.PLUS, new TitlePickers.Naming());
    items.add(action);
    var open =
        new TitlePickers.Open(
            TitlePickers.Kind.BRANCH, new Anchor(0, 0, 100, 100), typed, 0, items, false);
    var rows = TitlePickers.rows(open);
    assertThat(rows.getLast()).isEqualTo(action);
    assertThat(rows.subList(0, rows.size() - 1))
        .isEqualTo(
            TitlePickers.filter(items.subList(0, names.size()), TitlePickers.Item::name, typed));
  }

  @Provide
  Arbitrary<Git.Entry> entries() {
    return Arbitraries.of(
        new Git.Changed("a", Git.Change.UNMODIFIED, Git.Change.MODIFIED),
        new Git.Changed("b", Git.Change.ADDED, Git.Change.UNMODIFIED),
        new Git.Unmerged("c", Git.Conflict.BOTH_MODIFIED),
        new Git.Untracked("d"),
        new Git.Ignored("e"));
  }

  @Property
  void aTreeIsDirtyExactlyWhenATrackedFileChangedOrConflicts(
      @ForAll("listOfEntries") List<Git.Entry> list) {
    var status = new Git.Status(new Git.Head("1".repeat(40), "main", "", 0, 0), list);
    boolean tracked =
        list.stream().anyMatch(e -> !(e instanceof Git.Untracked || e instanceof Git.Ignored));
    assertThat(GitPanel.dirty(status)).isEqualTo(tracked);
  }

  @Provide
  Arbitrary<List<Git.Entry>> listOfEntries() {
    return entries().list().ofMaxSize(5);
  }
}
