package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import lotus.studio.domain.files.Builds.Root;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Laws of {@link Builds}: names, modules and roots read from a build's files. */
class BuildsLawsTest {

  @Provide
  Arbitrary<String> ids() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .withChars('-', '.')
        .ofMinLength(1)
        .ofMaxLength(12)
        .filter(s -> Character.isLetter(s.charAt(0)));
  }

  @Property
  void aPomsOwnArtifactIdIsItsName(
      @ForAll("ids") String own,
      @ForAll("ids") String parent,
      @ForAll("ids") String dependency,
      @ForAll("ids") String plugin,
      @ForAll long seed) {
    var parts =
        new ArrayList<>(
            List.of(
                "<parent><groupId>g</groupId><artifactId>" + parent + "</artifactId></parent>",
                "<dependencies><dependency><artifactId>"
                    + dependency
                    + "</artifactId></dependency></dependencies>",
                "<build><plugins><plugin><artifactId>"
                    + plugin
                    + "</artifactId></plugin></plugins></build>",
                "<!-- <artifactId>commented</artifactId> -->",
                "<artifactId>" + own + "</artifactId>"));
    Collections.shuffle(parts, new Random(seed));
    var pom = "<?xml version=\"1.0\"?>\n<project>\n" + String.join("\n", parts) + "\n</project>\n";
    assertThat(Builds.mavenName(pom)).contains(own);
  }

  @Provide
  Arbitrary<Map<String, Root>> roots() {
    var dir =
        Arbitraries.strings()
            .withCharRange('a', 'z')
            .ofMinLength(1)
            .ofMaxLength(6)
            .list()
            .ofMinSize(1)
            .ofMaxSize(3)
            .map(l -> String.join("/", l));
    return Arbitraries.maps(dir, Arbitraries.of(Root.class)).ofMaxSize(5);
  }

  @Property
  void theRootsAPomDeclaresAreReadBack(@ForAll("roots") Map<String, Root> roots) {
    var build = new StringBuilder("<build>");
    var resources = new StringBuilder("<resources>");
    var testResources = new StringBuilder("<testResources>");
    boolean source = false;
    boolean test = false;
    var expected = new LinkedHashMap<String, Root>();
    for (var e : roots.entrySet()) {
      switch (e.getValue()) {
        case SOURCE -> {
          if (!source) {
            build.append("<sourceDirectory>${project.basedir}/").append(e.getKey());
            build.append("</sourceDirectory>");
            source = true;
            expected.put(e.getKey(), Root.SOURCE);
          }
        }
        case TEST -> {
          if (!test) {
            build.append("<testSourceDirectory>").append(e.getKey());
            build.append("/</testSourceDirectory>");
            test = true;
            expected.put(e.getKey(), Root.TEST);
          }
        }
        case RESOURCES -> {
          resources.append("<resource><directory>").append(e.getKey());
          resources.append("</directory><filtering>true</filtering></resource>");
          expected.put(e.getKey(), Root.RESOURCES);
        }
        case TEST_RESOURCES -> {
          testResources.append("<testResource><directory>./").append(e.getKey());
          testResources.append("</directory></testResource>");
          expected.put(e.getKey(), Root.TEST_RESOURCES);
        }
      }
    }
    build.append(resources).append("</resources>").append(testResources);
    build.append("</testResources><directory>target</directory></build>");
    var pom = "<project><artifactId>a</artifactId>" + build + "</project>";
    assertThat(Builds.mavenRoots(pom)).isEqualTo(expected);
  }

  @Property
  void aDirectoryNamingAPropertyIsLeftOut(@ForAll("ids") String dir) {
    var pom =
        "<project><build><sourceDirectory>${src.dir}/"
            + dir
            + "</sourceDirectory></build></project>";
    assertThat(Builds.mavenRoots(pom)).isEmpty();
  }

  @Provide
  Arbitrary<Path> prefixes() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(5)
        .list()
        .ofMaxSize(4)
        .map(l -> Path.of("/", l.toArray(String[]::new)));
  }

  @Property
  void aFolderAtSrcSetLanguageIsARootAndOnlyItself(
      @ForAll("prefixes") Path prefix,
      @ForAll("sets") String set,
      @ForAll("languages") String language,
      @ForAll("ids") String below) {
    var folder = prefix.resolve("src").resolve(set).resolve(language);
    boolean test = set.toLowerCase().contains("test") || set.equals("it");
    var expected =
        language.equals("resources")
            ? test ? Root.TEST_RESOURCES : Root.RESOURCES
            : test ? Root.TEST : Root.SOURCE;
    assertThat(Builds.conventional(folder)).contains(expected);
    assertThat(Builds.conventional(folder.resolve(below))).isEmpty();
    assertThat(Builds.conventional(folder.getParent())).isEmpty();
  }

  @Provide
  Arbitrary<String> sets() {
    return Arbitraries.of("main", "test", "testFixtures", "integrationTest", "it", "jmh");
  }

  @Provide
  Arbitrary<String> languages() {
    return Arbitraries.of("java", "kotlin", "scala", "groovy", "resources");
  }

  @Property
  void aGradleSettingsFileNamesItsBuild(
      @ForAll("ids") String name, @ForAll boolean single, @ForAll @IntRange(max = 3) int lines) {
    var q = single ? "'" : "\"";
    var text =
        "pluginManagement { }\n".repeat(lines)
            + "rootProject.name = "
            + q
            + name
            + q
            + "\ninclude(\"core\")\n";
    assertThat(Builds.gradleName(text)).contains(name);
    assertThat(Builds.gradleName("include(\"core\")\n")).isEqualTo(Optional.empty());
  }

  @Property
  void aFolderIsAModuleWhenItHoldsABuildFile(
      @ForAll("ids") String other, @ForAll("buildFiles") String build) {
    assertThat(Builds.module(List.of(other, build))).isTrue();
    assertThat(Builds.module(List.of(other + ".txt"))).isFalse();
  }

  @Provide
  Arbitrary<String> buildFiles() {
    return Arbitraries.of(Builds.MODULE_FILES);
  }
}
