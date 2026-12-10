package lotus.studio.domain.pickers;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import lotus.api.Anchor;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.studio.domain.git.GitRules;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of the title bar pickers' filter, of the rows a picker shows, of the projects kept as
 * folders open, and of what counts as a dirty tree for a switch of branches.
 */
class PickerRulesLawsTest {

  private static final Function<String, String> SELF = Function.identity();

  @Provide
  Arbitrary<List<String>> names() {
    return Arbitraries.strings().withChars("abcAB-/ .").ofMaxLength(10).list().ofMaxSize(12);
  }

  @Provide
  Arbitrary<String> typed() {
    return Arbitraries.strings().withChars("abcAB-/ .").ofMaxLength(5);
  }

  @Provide
  Arbitrary<List<Path>> paths() {
    return Arbitraries.of("/a", "/b", "/c", "/d", "/a-wip")
        .map(Path::of)
        .list()
        .uniqueElements()
        .ofMaxSize(5);
  }

  @Provide
  Arbitrary<Path> path() {
    return Arbitraries.of("/a", "/b", "/c", "/d", "/a-wip").map(Path::of);
  }

  @Property
  void noWordsKeepsEveryItemInOrder(@ForAll("names") List<String> items) {
    assertThat(PickerRules.filter(items, SELF, "")).isEqualTo(items);
    assertThat(PickerRules.filter(items, SELF, "   ")).isEqualTo(items);
  }

  @Property
  void whatIsKeptIsASubsequenceWhoseNamesHoldEveryWord(
      @ForAll("names") List<String> items, @ForAll("typed") String typed) {
    var kept = PickerRules.filter(items, SELF, typed);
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
    var narrow = PickerRules.filter(items, SELF, typed + more);
    var wide = PickerRules.filter(items, SELF, typed);
    assertThat(wide).containsAll(narrow);
  }

  @Property
  void anItemsOwnNameKeepsIt(@ForAll("names") List<String> items) {
    for (var i : items) {
      assertThat(PickerRules.filter(items, SELF, i)).contains(i);
    }
  }

  @Property
  void theActionsAreAlwaysLastWhateverIsTyped(
      @ForAll("names") List<String> names, @ForAll("typed") String typed) {
    var items = new ArrayList<PickerItem>();
    for (var n : names) {
      items.add(new PickerItem.Branch(n, "", false, Optional.empty()));
    }
    var action = new PickerItem.Action("Create Branch…", Icons.PLUS, new PickerMessage.Naming());
    items.add(action);
    var open =
        new TitlePicker(
            TitlePicker.Kind.BRANCH, new Anchor(0, 0, 100, 100), typed, 0, items, false);
    var rows = PickerRules.rows(open);
    assertThat(rows.getLast()).isEqualTo(action);
    assertThat(rows.subList(0, rows.size() - 1))
        .isEqualTo(PickerRules.filter(items.subList(0, names.size()), PickerItem::name, typed));
  }

  @Property
  void joiningKeepsEveryProjectAndAddsAtMostTheOwner(
      @ForAll("paths") List<Path> projects, @ForAll("path") Path owner) {
    var before = Pickers.of(Path.of("/home"), projects);
    var after = PickerRules.joined(before, owner);
    assertThat(after.projects().subList(0, projects.size())).isEqualTo(projects);
    assertThat(after.projects()).contains(owner).doesNotHaveDuplicates();
    assertThat(after.projects().size() - projects.size()).isBetween(0, 1);
    assertThat(after.owner()).contains(owner);
    assertThat(PickerRules.joined(after, owner).projects()).isEqualTo(after.projects());
  }

  @Property
  void theOpenFolderIsListedFirstAndCheckedAndEveryProjectOnce(
      @ForAll("paths") List<Path> projects, @ForAll("path") Path root) {
    var p = PickerRules.joined(Pickers.of(Path.of("/home"), projects), root);
    var items = PickerRules.projects(p, root);
    assertThat(items.getFirst()).isInstanceOf(PickerItem.Folder.class);
    assertThat(((PickerItem.Folder) items.getFirst()).path()).isEqualTo(root);
    assertThat(items.stream().filter(PickerItem::current).count()).isEqualTo(1);
    assertThat(items.getLast().name()).isEqualTo("Open Folder…");
    var folders =
        items.stream()
            .filter(PickerItem.Folder.class::isInstance)
            .map(i -> ((PickerItem.Folder) i).path())
            .toList();
    assertThat(folders).doesNotHaveDuplicates().containsAll(projects);
  }

  @Property
  void aFolderBelongsToItselfOrAProjectOfItsRepository(
      @ForAll("paths") List<Path> projects,
      @ForAll("path") Path folder,
      @ForAll("paths") List<Path> checkouts) {
    var worktrees =
        checkouts.stream().map(p -> new Git.Worktree(p, "1".repeat(40), "", false, false)).toList();
    var owner = PickerRules.owner(projects, folder, worktrees);
    assertThat(
            owner.equals(folder)
                || projects.contains(owner)
                    && checkouts.contains(owner)
                    && checkouts.contains(folder))
        .isTrue();
  }

  @Example
  void aWorktreeOfAProjectBelongsToItAndIsShownInItsPlace() {
    var worktrees =
        List.of(
            new Git.Worktree(Path.of("/a"), "1".repeat(40), "main", false, false),
            new Git.Worktree(Path.of("/a-wip"), "2".repeat(40), "wip", false, false));
    var projects = List.of(Path.of("/b"), Path.of("/a"));
    var owner = PickerRules.owner(projects, Path.of("/a-wip"), worktrees);
    assertThat(owner).isEqualTo(Path.of("/a"));
    var p = PickerRules.joined(Pickers.of(Path.of("/home"), projects), owner);
    assertThat(p.projects()).isEqualTo(projects);
    assertThat(PickerRules.folders(p, Path.of("/a-wip")))
        .containsExactly(Path.of("/a-wip"), Path.of("/b"));
  }

  @Example
  void aProjectsPlaceIsShownFromHomeWithATilde() {
    var home = Path.of("/Users/ada");
    assertThat(PickerRules.where(home, home.resolve("work/shop"))).isEqualTo("~/work");
    assertThat(PickerRules.where(home, home.resolve("shop"))).isEqualTo("~");
    assertThat(PickerRules.where(home, Path.of("/srv/shop"))).isEqualTo("/srv");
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

  @Provide
  Arbitrary<List<Git.Entry>> listOfEntries() {
    return entries().list().ofMaxSize(5);
  }

  @Property
  void aTreeIsDirtyExactlyWhenATrackedFileChangedOrConflicts(
      @ForAll("listOfEntries") List<Git.Entry> list) {
    var status = new Git.Status(new Git.Head("1".repeat(40), "main", "", 0, 0), list);
    boolean tracked =
        list.stream().anyMatch(e -> !(e instanceof Git.Untracked || e instanceof Git.Ignored));
    assertThat(GitRules.dirty(status)).isEqualTo(tracked);
  }
}
