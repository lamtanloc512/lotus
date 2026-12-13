package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalInt;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** Java's version numbers read to their feature release, and the release a build requires. */
class JavaVersionsLawsTest {

  @Property
  void everyWayOfWritingAReleaseIsThatRelease(
      @ForAll @IntRange(min = 2, max = 40) int n,
      @ForAll @IntRange(min = 0, max = 30) int minor,
      @ForAll @IntRange(min = 0, max = 30) int patch) {
    assertThat(JavaVersions.feature(String.valueOf(n))).hasValue(n);
    assertThat(JavaVersions.feature(n + "." + minor + "." + patch)).hasValue(n);
    assertThat(JavaVersions.feature("1." + n)).hasValue(n);
    assertThat(JavaVersions.feature("1_" + n)).hasValue(n);
  }

  @Property
  void aPomThatNamesAReleaseRequiresIt(
      @ForAll @IntRange(min = 8, max = 40) int n, @ForAll("tags") String tag) {
    var pom = "<project><properties><" + tag + ">" + n + "</" + tag + "></properties></project>";
    assertThat(JavaVersions.maven(pom)).hasValue(n);
  }

  @net.jqwik.api.Provide
  net.jqwik.api.Arbitrary<String> tags() {
    return net.jqwik.api.Arbitraries.of(
        "maven.compiler.release",
        "maven.compiler.source",
        "maven.compiler.target",
        "java.version",
        "release");
  }

  @Property
  void aGradleBuildThatNamesAReleaseRequiresIt(
      @ForAll @IntRange(min = 8, max = 40) int n, @ForAll("gradle") String form) {
    assertThat(JavaVersions.gradle(form.replace("#", String.valueOf(n)))).hasValue(n);
  }

  @net.jqwik.api.Provide
  net.jqwik.api.Arbitrary<String> gradle() {
    return net.jqwik.api.Arbitraries.of(
        "java { toolchain { languageVersion = JavaLanguageVersion.of(#) } }",
        "kotlin { jvmToolchain(#) }",
        "sourceCompatibility = '#'",
        "targetCompatibility = JavaVersion.VERSION_#",
        "java.sourceCompatibility = JavaVersion.VERSION_1_#");
  }

  @Example
  void theHighestOfSeveralIsRequired() {
    var pom =
        "<maven.compiler.source>11</maven.compiler.source>"
            + "<maven.compiler.release>21</maven.compiler.release>";
    assertThat(JavaVersions.maven(pom)).hasValue(21);
    assertThat(JavaVersions.gradle("sourceCompatibility = JavaVersion.VERSION_1_8")).hasValue(8);
  }

  @Example
  void textThatNamesNoneRequiresNothing() {
    assertThat(JavaVersions.maven("<project><version>1.2.3</version></project>"))
        .isEqualTo(OptionalInt.empty());
    assertThat(JavaVersions.gradle("plugins { id 'application' }")).isEqualTo(OptionalInt.empty());
    assertThat(JavaVersions.feature("abc")).isEmpty();
  }
}
