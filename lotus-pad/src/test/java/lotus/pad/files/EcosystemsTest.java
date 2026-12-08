package lotus.pad.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import lotus.pad.files.Libraries.Lib;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A project's libraries read from the disk, and read again only when its manifests change. */
class EcosystemsTest {

  private Path project;

  @BeforeEach
  void project() throws IOException {
    project = Files.createTempDirectory("ecosystems").toRealPath();
    Files.writeString(
        project.resolve("package.json"),
        """
        {"name":"app","dependencies":{"react":"^18.0.0","@types/node":"^20.0.0"},
         "devDependencies":{"vitest":"^1.0.0"}}
        """);
    for (var p : new String[] {"react", "@types/node"}) {
      var dir = Files.createDirectories(project.resolve("node_modules").resolve(p));
      Files.writeString(
          dir.resolve("package.json"), "{\"name\":\"" + p + "\",\"version\":\"1.2.3\"}");
    }
    Files.writeString(project.resolve("pnpm-lock.yaml"), "lockfileVersion: 9\n");
  }

  @AfterEach
  void clean() throws IOException {
    try (var walk = Files.walk(project)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Test
  void aNodeProjectsPackagesAreReadWithTheirInstalledVersions() {
    var libs = Ecosystems.read(project);
    assertThat(libs)
        .extracting(Lib::name, Lib::version, Lib::installed, Lib::group)
        .containsExactly(
            tuple("@types/node", "1.2.3", true, "dependencies"),
            tuple("react", "1.2.3", true, "dependencies"),
            tuple("vitest", "^1.0.0", false, "devDependencies"),
            tuple("node_modules", "", true, ""));
    assertThat(libs.get(2).hint()).isEqualTo("pnpm install");
  }

  @Test
  void theSameManifestsGiveTheSameListAndAChangeReadsAgain() throws IOException {
    var first = Ecosystems.read(project);
    assertThat(Ecosystems.read(project)).isSameAs(first);
    var json = project.resolve("package.json");
    Files.writeString(json, "{\"dependencies\":{\"react\":\"^18.0.0\"}}");
    Files.setLastModifiedTime(json, FileTime.fromMillis(System.currentTimeMillis() + 5_000));
    var again = Ecosystems.read(project);
    assertThat(again)
        .isNotSameAs(first)
        .extracting(Lib::name)
        .contains("react")
        .doesNotContain("vitest");
  }

  @Test
  void aFolderOfNoEcosystemHasNoLibraries() throws IOException {
    var empty = Files.createDirectories(project.resolve("plain"));
    assertThat(Ecosystems.read(empty)).isEmpty();
  }
}
