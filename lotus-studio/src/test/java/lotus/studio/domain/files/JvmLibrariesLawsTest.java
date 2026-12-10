package lotus.studio.domain.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lotus.studio.domain.files.Libraries.Caches;
import lotus.studio.domain.files.Libraries.Lib;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A Java project's class path, as its server lists it, read as External Libraries (ADR 0100). */
class JvmLibrariesLawsTest {

  private static final Path M2 = Path.of("/home/me/.m2/repository");
  private static final Path GRADLE = Path.of("/home/me/.gradle/caches/modules-2/files-2.1");
  private static final Caches CACHES = new Caches(M2, GRADLE);
  private static final Path PROJECT = Path.of("/work/app");

  /** A Maven artifact: its group, name, version and classifier (empty: none). */
  record Coord(String group, String artifact, String version, String classifier) {
    Path jar() {
      var dir = M2;
      for (var g : group.split("\\.")) {
        dir = dir.resolve(g);
      }
      dir = dir.resolve(artifact).resolve(version);
      return dir.resolve(
          artifact + "-" + version + (classifier.isEmpty() ? "" : "-" + classifier) + ".jar");
    }

    Path sources() {
      return jar().resolveSibling(artifact + "-" + version + "-sources.jar");
    }

    String name() {
      return group + ":" + artifact + (classifier.isEmpty() ? "" : ":" + classifier);
    }
  }

  @Provide
  Arbitrary<Coord> coords() {
    var word = Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(6);
    var group = word.list().ofMinSize(1).ofMaxSize(3).map(l -> String.join(".", l));
    var version =
        Combinators.combine(
                Arbitraries.integers().between(0, 30),
                Arbitraries.integers().between(0, 30),
                Arbitraries.of("", "-SNAPSHOT", "-alpha"))
            .as((a, b, c) -> a + "." + b + c);
    var classifier = Arbitraries.of("", "", "", "tests", "macos-arm64");
    return Combinators.combine(group, word, version, classifier).as(Coord::new);
  }

  @Provide
  Arbitrary<List<Coord>> classpaths() {
    return coords().list().ofMaxSize(12);
  }

  private static List<String> entries(List<Coord> coords, List<Path> folders) {
    var out = new ArrayList<String>();
    for (int i = 0; i < coords.size(); i++) {
      out.add(coords.get(i).jar().toString());
      if (i < folders.size()) {
        out.add(folders.get(i).toString());
      }
    }
    return out;
  }

  private static List<Path> modules(int n) {
    var out = new ArrayList<Path>();
    for (int i = 0; i < n; i++) {
      out.add(PROJECT.resolve("module" + i).resolve("target/classes"));
    }
    return out;
  }

  @Property
  void eachJarOfTheClassPathIsOneLibraryAndAFolderIsNone(@ForAll("classpaths") List<Coord> coords) {
    var cp = entries(coords, modules(coords.size()));
    cp.addAll(entries(coords, List.of()));
    var libs = Libraries.jvm(cp, CACHES, p -> true, p -> List.of());
    var jars = new LinkedHashSet<Path>();
    coords.forEach(c -> jars.add(c.jar()));
    assertThat(libs).hasSize(jars.size());
    assertThat(libs).allSatisfy(l -> assertThat(l.path().toString()).doesNotContain("target"));
  }

  @Property
  void aMavenJarIsItsGroupAndArtifactAtItsVersion(@ForAll("coords") Coord c) {
    var lib = Libraries.jvm(List.of(c.jar().toString()), CACHES, p -> true, p -> List.of());
    assertThat(lib)
        .singleElement()
        .satisfies(l -> {
          assertThat(l.name()).isEqualTo(c.name());
          assertThat(l.version()).isEqualTo(c.version());
          assertThat(l.group()).isEqualTo(Libraries.MAVEN);
          assertThat(l.direct()).isTrue();
        });
  }

  @Property
  void theSourcesJarIsOpenedWhenItIsThereElseTheJar(
      @ForAll("coords") Coord c, @ForAll boolean sources, @ForAll boolean jar) {
    var there = new HashSet<Path>();
    if (jar) {
      there.add(c.jar());
    }
    if (sources) {
      there.add(c.sources());
    }
    var l =
        Libraries.jvm(List.of(c.jar().toString()), CACHES, there::contains, p -> List.of())
            .getFirst();
    assertThat(l.installed()).isEqualTo(jar);
    assertThat(l.path()).isEqualTo(jar && sources ? c.sources() : c.jar());
    assertThat(l.hint())
        .isEqualTo(!jar ? Libraries.MAVEN_RESOLVE : sources ? "" : Libraries.MAVEN_SOURCES);
  }

  @Property
  void aGradleJarFindsItsSourcesUnderAnotherHash(
      @ForAll("coords") Coord c, @ForAll boolean sources) {
    var version = GRADLE.resolve(c.group()).resolve(c.artifact()).resolve(c.version());
    var jar = version.resolve("aaaa").resolve(c.artifact() + "-" + c.version() + ".jar");
    var src = version.resolve("bbbb").resolve(c.artifact() + "-" + c.version() + "-sources.jar");
    Map<Path, List<Path>> folders =
        Map.of(version, List.of(version.resolve("aaaa"), version.resolve("bbbb")));
    var l =
        Libraries.jvm(
                List.of(jar.toString()),
                CACHES,
                p -> p.equals(jar) || sources && p.equals(src),
                p -> folders.getOrDefault(p, List.of()))
            .getFirst();
    assertThat(l.name()).isEqualTo(c.group() + ":" + c.artifact());
    assertThat(l.version()).isEqualTo(c.version());
    assertThat(l.group()).isEqualTo(Libraries.GRADLE);
    assertThat(l.path()).isEqualTo(sources ? src : jar);
  }

  @Property
  void distinctCoordinatesAreDistinctLibraries(@ForAll("classpaths") List<Coord> coords) {
    var libs =
        Libraries.jvm(
            coords.stream().map(c -> c.jar().toString()).toList(),
            CACHES,
            p -> true,
            p -> List.of());
    Set<String> keys = new HashSet<>();
    libs.forEach(l -> keys.add(l.name() + "\u0000" + l.version()));
    var wanted = new HashSet<String>();
    coords.forEach(c -> wanted.add(c.name() + "\u0000" + c.version()));
    assertThat(keys).isEqualTo(wanted);
  }

  @Property
  void anyClassPathGivesAnAnswer(@ForAll List<String> classpath) {
    List<Lib> libs = Libraries.jvm(classpath, CACHES, p -> false, p -> List.of());
    assertThat(libs.size()).isLessThanOrEqualTo(classpath.size());
  }

  @Example
  void aJarOfNoCacheIsItsFilesName() {
    var jar = PROJECT.resolve("lib/vendor-thing.jar");
    assertThat(Libraries.jvm(List.of(jar.toString()), CACHES, p -> true, p -> List.of()))
        .singleElement()
        .satisfies(l -> {
          assertThat(l.name()).isEqualTo("vendor-thing");
          assertThat(l.group()).isEqualTo(Libraries.JARS);
          assertThat(l.path()).isEqualTo(jar);
        });
  }

  @Example
  void aSettingsFileNamesTheLocalRepository() {
    var home = Path.of("/home/me");
    assertThat(
            Libraries.localRepository(
                "<settings><localRepository>${user.home}/repo</localRepository></settings>", home))
        .contains(Path.of("/home/me/repo"));
    assertThat(Libraries.localRepository("<localRepository>~/r</localRepository>", home))
        .contains(Path.of("/home/me/r"));
    assertThat(
            Libraries.localRepository(
                "<!-- <localRepository>/x</localRepository> --><settings/>", home))
        .isEmpty();
  }
}
