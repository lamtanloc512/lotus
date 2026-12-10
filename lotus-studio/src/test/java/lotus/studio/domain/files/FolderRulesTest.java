package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The folder panel's rules: a row is shown only under unfolded folders, folding twice changes
 * nothing, a folder gone from disk is forgotten with all under it, and only folders the panel shows
 * are listed again, and the folders followed on disk are the panel's and the open files'.
 */
class FolderRulesTest {

  private static final Path ROOT = Path.of("/p");
  private static final Path SRC = ROOT.resolve("src");
  private static final Path MAIN = SRC.resolve("main");
  private static final Path DOCS = ROOT.resolve("docs");

  private static Entry dir(Path p) {
    return new Entry(p, true);
  }

  private static Entry file(Path p) {
    return new Entry(p, false);
  }

  /** The root holding src/ (with main/ and A.java) and docs/, every folder listed. */
  private static Folder listedAll() {
    var f = FolderRules.opened(ROOT);
    f = FolderRules.listed(f, ROOT, List.of(dir(SRC), dir(DOCS), file(ROOT.resolve("pom.xml"))));
    f = FolderRules.listed(f, SRC, List.of(dir(MAIN), file(SRC.resolve("A.java"))));
    f = FolderRules.listed(f, MAIN, List.of(file(MAIN.resolve("B.java"))));
    return FolderRules.listed(f, DOCS, List.of(file(DOCS.resolve("x.md"))));
  }

  @Provide
  Arbitrary<List<Path>> toggles() {
    return Arbitraries.of(SRC, MAIN, DOCS).list().ofMaxSize(8);
  }

  /** Law: the project's own row is first; a row's folders up to the root are all unfolded. */
  @Property
  void aRowIsShownOnlyUnderUnfoldedFolders(@ForAll("toggles") List<Path> toggles) {
    var f = listedAll();
    for (var t : toggles) {
      f = FolderRules.toggle(f, t);
    }
    var rows = f.rows();
    assertThat(rows.getFirst().project()).isTrue();
    assertThat(rows.getFirst().entry().path()).isEqualTo(ROOT);
    for (var r : rows.subList(1, rows.size())) {
      for (var up = r.entry().path().getParent(); !up.equals(ROOT); up = up.getParent()) {
        assertThat(f.open()).contains(up);
      }
      assertThat(r.depth()).isEqualTo(ROOT.relativize(r.entry().path()).getNameCount());
    }
  }

  /** Law: folding a folder twice changes nothing. */
  @Property
  void togglingTwiceChangesNothing(
      @ForAll("toggles") List<Path> toggles, @ForAll("folders") Path dir) {
    var f = listedAll();
    for (var t : toggles) {
      f = FolderRules.toggle(f, t);
    }
    assertThat(FolderRules.toggle(FolderRules.toggle(f, dir), dir)).isEqualTo(f);
  }

  @Provide
  Arbitrary<Path> folders() {
    return Arbitraries.of(SRC, MAIN, DOCS);
  }

  /** Law: what is listed again is what changed and is shown. */
  @Property
  void onlyShownFoldersAreListedAgain(
      @ForAll("toggles") List<Path> toggles, @ForAll("changes") Set<Path> changed) {
    var f = listedAll();
    for (var t : toggles) {
      f = FolderRules.toggle(f, t);
    }
    var stale = FolderRules.stale(f, changed);
    assertThat(f.watched()).containsAll(stale);
    assertThat(changed).containsAll(stale);
  }

  /** Law: the folders followed are those the panel shows and every open file's, and no others. */
  @Property
  void theFoldersFollowedAreThePanelsAndTheOpenFiles(
      @ForAll("toggles") List<Path> toggles, @ForAll("openFiles") List<Path> files) {
    var f = listedAll();
    for (var t : toggles) {
      f = FolderRules.toggle(f, t);
    }
    var followed = FolderRules.followed(f, files);
    assertThat(followed).containsAll(f.watched());
    for (var file : files) {
      assertThat(followed).contains(file.getParent());
    }
    for (var dir : followed) {
      assertThat(
              f.watched().contains(dir) || files.stream().anyMatch(x -> dir.equals(x.getParent())))
          .isTrue();
    }
  }

  @Provide
  Arbitrary<List<Path>> openFiles() {
    return Arbitraries.of(
            ROOT.resolve("pom.xml"),
            SRC.resolve("A.java"),
            MAIN.resolve("B.java"),
            Path.of("/elsewhere/c.txt"))
        .list()
        .ofMaxSize(4);
  }

  @Provide
  Arbitrary<Set<Path>> changes() {
    return Arbitraries.of(ROOT, SRC, MAIN, DOCS, Path.of("/elsewhere")).set();
  }

  @Example
  void aFolderGoneFromDiskIsForgottenWithAllUnderIt() {
    var f = FolderRules.toggle(FolderRules.toggle(listedAll(), SRC), MAIN);
    f = f.selected(Optional.of(MAIN.resolve("B.java")));
    var after = FolderRules.listed(f, ROOT, List.of(dir(DOCS)));
    assertThat(after.listed().keySet()).containsExactlyInAnyOrder(ROOT, DOCS);
    assertThat(after.open()).isEmpty();
    assertThat(after.selected()).isEmpty();
    var names = new ArrayList<String>();
    after.rows().stream().filter(r -> !r.project()).forEach(r -> names.add(r.entry().name()));
    assertThat(names).containsExactly("docs");
  }

  @Example
  void aListingFromAnotherRootIsIgnored() {
    var f = listedAll();
    assertThat(FolderRules.listed(f, Path.of("/other"), List.of(file(Path.of("/other/z")))))
        .isEqualTo(f);
  }
}
