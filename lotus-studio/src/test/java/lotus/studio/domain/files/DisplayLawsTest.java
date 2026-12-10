package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link Display}: which entries of a folder the panel shows, and in what order. */
class DisplayLawsTest {

  private static final Path ROOT = Path.of("/p").toAbsolutePath();

  @Provide
  Arbitrary<List<Entry>> listings() {
    var names = Arbitraries.of("a", "B", ".hidden", "c.txt", ".git", "Zed", "node", "x.log");
    var entry =
        Combinators.combine(names, Arbitraries.of(true, false))
            .as((n, folder) -> new Entry(ROOT.resolve(n), folder));
    return entry.list().ofMaxSize(8).uniqueElements(e -> e.path());
  }

  @Provide
  Arbitrary<Display> displays() {
    return Combinators.combine(
            Arbitraries.of(true, false),
            Arbitraries.of(Display.Sort.class),
            Arbitraries.of("", Display.EXCLUSIONS, "*.log", "**/.git, B"))
        .as(Display::new);
  }

  @Property
  void keepsASubsetOnceEach(
      @ForAll("listings") List<Entry> listing, @ForAll("displays") Display d) {
    var shown = d.shown(listing, ROOT);
    assertThat(listing).containsAll(shown);
    assertThat(new HashSet<>(shown)).hasSize(shown.size());
  }

  @Property
  void nothingHiddenAndNoExclusionsKeepsAll(
      @ForAll("listings") List<Entry> listing, @ForAll Display.Sort sort) {
    assertThat(new Display(false, sort, "").shown(listing, ROOT))
        .containsExactlyInAnyOrderElementsOf(listing);
  }

  @Property
  void hidingLeavesNoDotName(
      @ForAll("listings") List<Entry> listing, @ForAll("displays") Display d) {
    var hiding = new Display(true, d.sort(), d.exclusions());
    assertThat(hiding.shown(listing, ROOT)).noneMatch(e -> e.name().startsWith("."));
  }

  @Property
  void noKeptEntryIsExcluded(
      @ForAll("listings") List<Entry> listing, @ForAll("displays") Display d) {
    assertThat(d.shown(listing, ROOT)).noneMatch(e -> d.excluded(ROOT, e.path()));
  }

  @Property
  void theOrderIsTheSortsWhateverTheListings(
      @ForAll("listings") List<Entry> listing, @ForAll("displays") Display d) {
    var shown = d.shown(listing, ROOT);
    var reversed = d.shown(listing.reversed(), ROOT);
    assertThat(reversed).isEqualTo(shown);
    for (int i = 1; i < shown.size(); i++) {
      var a = shown.get(i - 1);
      var b = shown.get(i);
      switch (d.sort()) {
        case DIRECTORIES_FIRST -> assertThat(!a.folder() && b.folder()).isFalse();
        case FILES_FIRST -> assertThat(a.folder() && !b.folder()).isFalse();
        case MIXED ->
            assertThat(a.name().toLowerCase(Locale.ROOT))
                .isLessThanOrEqualTo(b.name().toLowerCase(Locale.ROOT));
      }
    }
  }

  @Example
  void theDefaultsHideDotFilesAndPutFoldersFirst() {
    var listing =
        List.of(
            new Entry(ROOT.resolve("b.txt"), false),
            new Entry(ROOT.resolve(".env"), false),
            new Entry(ROOT.resolve("src"), true),
            new Entry(ROOT.resolve("A.md"), false));
    assertThat(Display.DEFAULT.shown(listing, ROOT).stream().map(Entry::name))
        .containsExactly("src", "A.md", "b.txt");
  }

  @Example
  void anExclusionLeavesOutOnlyInsideTheRoot() {
    var d = new Display(false, Display.Sort.MIXED, "*.log");
    var inside = new Entry(ROOT.resolve("x.log"), false);
    var outside = new Entry(Path.of("/lib/x.log").toAbsolutePath(), false);
    assertThat(d.shown(List.of(inside, outside), ROOT)).containsExactly(outside);
  }

  @Example
  void unfoldingOpensTheParentsAndLeavesThePickedRow() {
    var f = FolderRules.opened(ROOT).selected(Optional.of(ROOT.resolve("z")));
    var file = ROOT.resolve("a/b/c.txt");
    var after = PanelRules.unfolded(f, file);
    assertThat(after.open()).isEqualTo(Set.of(ROOT.resolve("a"), ROOT.resolve("a/b")));
    assertThat(after.selected()).isEqualTo(f.selected());
    assertThat(PanelRules.unfolded(after, file)).isSameAs(after);
  }
}
