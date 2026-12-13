package lotus.studio.domain.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.studio.domain.files.Libraries.Lib;
import lotus.studio.domain.files.Runtimes;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Whether a folder is ready: libraries installed and a JDK at least as new as its builds require;
 * else one need per install command, and the JDK's need last.
 */
class ReadinessLawsTest {

  private static final Path ROOT = Path.of("/p");
  private static final Path WEB = ROOT.resolve("web");

  private static Lib lib(String name, boolean installed, String hint) {
    return new Lib(name, "1.0", WEB.resolve(name), "Node", true, installed, hint, "npm");
  }

  private static Runtimes runtimes(int jdk, int required) {
    var home = Path.of("/jdk/" + jdk);
    return new Runtimes(
        true,
        List.of(new Runtimes.Installed(home, jdk + ".0.1")),
        Optional.of(home),
        Map.of(ROOT, required),
        Runtimes.Chosen.NONE);
  }

  @Property
  void installedLibrariesAndANewEnoughJdkNeedNothing(
      @ForAll @IntRange(min = 8, max = 30) int required,
      @ForAll @IntRange(min = 0, max = 10) int more) {
    var libs = Map.of(WEB, List.of(lib("a", true, "npm install"), lib("b", true, "")));
    assertThat(Readiness.needs(Optional.of(ROOT), libs, runtimes(required + more, required), ""))
        .isEmpty();
  }

  @Property
  void anOlderJdkIsANeedWithNoCommand(
      @ForAll @IntRange(min = 9, max = 30) int required,
      @ForAll @IntRange(min = 1, max = 8) int less) {
    var needs =
        Readiness.needs(Optional.of(ROOT), Map.of(), runtimes(required - less, required), "");
    assertThat(needs).hasSize(1);
    assertThat(needs.getFirst().kind()).isEqualTo(Readiness.Kind.JDK);
    assertThat(needs.getFirst().fix()).isEmpty();
    assertThat(needs.getFirst().text()).contains("JDK " + required);
  }

  @Example
  void oneNeedPerInstallCommandThenTheJdk() {
    var libs =
        Map.of(
            WEB,
            List.of(
                lib("a", false, "npm install"),
                lib("b", false, "npm install"),
                lib("c", false, "npm ci"),
                lib("d", true, "npm install")));
    var needs = Readiness.needs(Optional.of(ROOT), libs, runtimes(17, 21), "");
    assertThat(needs)
        .extracting(Readiness.Need::kind, Readiness.Need::fix)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                Readiness.Kind.DEPENDENCIES, Optional.of("npm install")),
            org.assertj.core.groups.Tuple.tuple(Readiness.Kind.DEPENDENCIES, Optional.of("npm ci")),
            org.assertj.core.groups.Tuple.tuple(Readiness.Kind.JDK, Optional.empty()));
    assertThat(needs.getFirst().text()).isEqualTo("web: 2 libraries not installed");
    assertThat(needs.getFirst().project()).isEqualTo(WEB);
  }

  @Example
  void aChosenJdkThatIsNotThereIsANeed() {
    var needs = Readiness.needs(Optional.of(ROOT), Map.of(), runtimes(25, 21), "/gone");
    assertThat(needs).singleElement().satisfies(n -> assertThat(n.text()).contains("/gone"));
  }

  @Example
  void aChosenJdkFoundThroughALinkIsTheOneInUse() {
    var real = Path.of("/jdk/17");
    var r =
        new Runtimes(
            true,
            List.of(
                new Runtimes.Installed(real, "17.0.2"),
                new Runtimes.Installed(Path.of("/jdk/25"), "25")),
            Optional.of(Path.of("/jdk/25")),
            Map.of(ROOT, 21),
            new Runtimes.Chosen("/link/current", Optional.of(real)));
    assertThat(r.inUse("/link/current")).map(Runtimes.Installed::feature).hasValue(17);
    assertThat(r.inUse("")).map(Runtimes.Installed::feature).hasValue(25);
    assertThat(Readiness.needs(Optional.of(ROOT), Map.of(), r, "/link/current"))
        .singleElement()
        .satisfies(n -> assertThat(n.text()).isEqualTo("Needs JDK 21; uses JDK 17"));
  }

  @Example
  void nothingIsSaidOfTheJdkBeforeItIsReadOrWhenNoBuildAsks() {
    assertThat(Readiness.needs(Optional.of(ROOT), Map.of(), Runtimes.NONE, "")).isEmpty();
    var noBuild = new Runtimes(true, List.of(), Optional.empty(), Map.of(), Runtimes.Chosen.NONE);
    assertThat(Readiness.needs(Optional.of(ROOT), Map.of(), noBuild, "")).isEmpty();
  }
}
