package lotus.studio.domain.quickopen;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * {@link Ignored} and {@link Globs}: a folder left out takes what is in it, skipped and hidden
 * names go at any depth, no globs leave nothing out, and the index holds nothing they leave out.
 */
class IgnoredLawsTest {

  @Provide
  Arbitrary<String> paths() {
    var name =
        Arbitraries.of(
            "src",
            "a",
            ".git",
            "node_modules",
            "target",
            "Main.java",
            "x.log",
            "deep",
            ".DS_Store",
            "CVS",
            ".env",
            "b.txt");
    return name.list().ofMinSize(1).ofMaxSize(5).map(l -> String.join("/", l));
  }

  @Provide
  Arbitrary<String> globs() {
    return Arbitraries.of(
        "**/.git",
        "*.log",
        "src",
        "src/**",
        "**/deep/*.java",
        "a/b.txt",
        "?.txt",
        "**/{CVS,.DS_Store}",
        "[ab]");
  }

  /** Law: what a folder's glob leaves out includes everything in it. */
  @Property(tries = 500)
  void whatAGlobLeavesOutIncludesWhatIsInIt(
      @ForAll("globs") String glob, @ForAll("paths") String path, @ForAll("paths") String inside) {
    var g = Globs.of(glob);
    if (g.excludes(path)) {
      assertThat(g.excludes(path + "/" + inside)).isTrue();
    }
  }

  /** Law: no globs leave nothing out. */
  @Property(tries = 200)
  void noGlobsLeaveNothingOut(@ForAll("paths") String path) {
    assertThat(Globs.of("").excludes(path)).isFalse();
    assertThat(Globs.NONE.excludes(path)).isFalse();
  }

  /** Law: a folder the walk skips takes everything in it out of the index. */
  @Property(tries = 500)
  void aSkippedFolderTakesWhatIsInIt(@ForAll("paths") String path, @ForAll("paths") String inside) {
    if (Ignored.folder(path) || Ignored.excludes(path + "/x")) {
      assertThat(Ignored.excludes(path + "/" + inside)).isTrue();
    }
  }

  /** Law: a skipped or hidden folder's name is left out at any depth. */
  @Property(tries = 300)
  void skippedNamesGoAtAnyDepth(
      @ForAll("paths") String folders,
      @ForAll("paths") String inside,
      @ForAll("skipped") String name) {
    assertThat(Ignored.excludes(folders + "/" + name + "/" + inside)).isTrue();
    assertThat(Ignored.excludes(name + "/" + inside)).isTrue();
  }

  @Provide
  Arbitrary<List<String>> lists() {
    return paths().list().ofMaxSize(20);
  }

  @Provide
  Arbitrary<String> skipped() {
    return Arbitraries.oneOf(Arbitraries.of(List.copyOf(Ignored.SKIPPED)), Arbitraries.of(".x"));
  }

  /** Law: the index holds nothing {@link Ignored} leaves out. */
  @Property(tries = 200)
  void theIndexHoldsNothingLeftOut(@ForAll("lists") List<String> paths) {
    var root = Path.of("/p");
    var index = FileIndex.of(root, paths.stream().map(root::resolve).toList(), FileIndex.LIMIT);
    for (var f : index.files()) {
      assertThat(Ignored.excludes(root.relativize(f.path()).toString())).isFalse();
    }
    assertThat(index.files().stream().map(FileIndex.File::path).distinct().count())
        .isEqualTo(index.files().size());
  }

  @Example
  void theUsualRulesMeanWhatTheySay() {
    assertThat(Ignored.excludes("src/Main.java")).isFalse();
    assertThat(Ignored.excludes(".gitignore")).isTrue();
    assertThat(Ignored.excludes("a/.git/config")).isTrue();
    assertThat(Ignored.excludes("web/node_modules/x/index.js")).isTrue();
    assertThat(Ignored.excludes("target/classes/A.class")).isTrue();
    assertThat(Ignored.excludes("docs/CVS/x")).isFalse();
    assertThat(Ignored.excludes("docs/targets/x")).isFalse();
    assertThat(Globs.of("src/*.java, **/{CVS, .DS_Store}").excludes("src/Main.java")).isTrue();
    assertThat(Globs.of("src/*.java").excludes("src/deep/Main.java")).isFalse();
  }
}
