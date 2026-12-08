package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.pad.files.Globs;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * {@link Globs}: a folder left out takes what is in it, no globs leave nothing out, a plain name
 * goes at any depth.
 */
class GlobsLawsTest {

  @Provide
  Arbitrary<String> paths() {
    var name =
        Arbitraries.of(
            "src",
            "a",
            ".git",
            "node_modules",
            "Main.java",
            "x.log",
            "deep",
            ".DS_Store",
            "CVS",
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
        "[ab]",
        WorkbenchSettings.EXCLUSIONS);
  }

  @Property(tries = 500)
  void whatAFolderLeavesOutIncludesWhatIsInIt(
      @ForAll("globs") String glob, @ForAll("paths") String path, @ForAll("paths") String inside) {
    var g = Globs.of(glob);
    if (g.excludes(path)) {
      assertThat(g.excludes(path + "/" + inside)).isTrue();
    }
  }

  @Property(tries = 200)
  void noGlobsLeaveNothingOut(@ForAll("paths") String path) {
    assertThat(Globs.of("").excludes(path)).isFalse();
    assertThat(Globs.NONE.excludes(path)).isFalse();
  }

  @Property(tries = 200)
  void aPlainNameIsLeftOutAtAnyDepth(@ForAll("paths") String folders) {
    var g = Globs.of("node_modules");
    assertThat(g.excludes(folders + "/node_modules")).isTrue();
    assertThat(g.excludes("node_modules")).isTrue();
  }

  @Example
  void theUsualGlobsMeanWhatTheySay() {
    var zed = Globs.of(WorkbenchSettings.EXCLUSIONS);
    assertThat(zed.excludes(".git")).isTrue();
    assertThat(zed.excludes("sub/.git/config")).isTrue();
    assertThat(zed.excludes(".gitignore")).isFalse();
    assertThat(zed.excludes("src/Main.java")).isFalse();
    var some = Globs.of("src/*.java, **/{CVS, .DS_Store}, [!a]x");
    assertThat(some.excludes("src/Main.java")).isTrue();
    assertThat(some.excludes("src/deep/Main.java")).isFalse();
    assertThat(some.excludes("a/.DS_Store")).isTrue();
    assertThat(some.excludes("bx")).isTrue();
    assertThat(some.excludes("ax")).isFalse();
    assertThat(
            Globs.of("*.log")
                .excludes(
                    List.of("a", "b", "c.log").stream()
                        .reduce((x, y) -> x + "/" + y)
                        .orElseThrow()))
        .isTrue();
  }
}
