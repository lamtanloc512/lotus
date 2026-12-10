package lotus.studio.infrastructure.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.Comparator;
import java.util.Optional;
import lotus.studio.domain.files.Libraries.Lib;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * A project's libraries read from the disk by the {@link Ecosystems} performer, and read again only
 * when its manifests change.
 */
class EcosystemsTest {

  private final Ecosystems ecosystems = new Ecosystems();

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
    var libs = ecosystems.read(project);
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
    var first = ecosystems.read(project);
    assertThat(ecosystems.read(project)).isSameAs(first);
    var json = project.resolve("package.json");
    Files.writeString(json, "{\"dependencies\":{\"react\":\"^18.0.0\"}}");
    Files.setLastModifiedTime(json, FileTime.fromMillis(System.currentTimeMillis() + 5_000));
    var again = ecosystems.read(project);
    assertThat(again)
        .isNotSameAs(first)
        .extracting(Lib::name)
        .contains("react")
        .doesNotContain("vitest");
  }

  @Test
  void aPackageInstalledLaterIsReadThoughNoManifestChanged() throws IOException {
    Files.createDirectories(project.resolve(".venv"));
    Files.writeString(project.resolve(".venv/pyvenv.cfg"), "home = /usr/bin\n");
    var site = Files.createDirectories(project.resolve(".venv/lib/python3.12/site-packages"));
    Files.createDirectories(site.resolve("six-1.16.0.dist-info"));
    var first = ecosystems.read(project);
    assertThat(first).extracting(Lib::name).contains("six").doesNotContain("requests");
    Files.createDirectories(site.resolve("requests-2.32.0.dist-info"));
    Files.setLastModifiedTime(site, FileTime.fromMillis(System.currentTimeMillis() + 5_000));
    assertThat(ecosystems.read(project)).extracting(Lib::name).contains("six", "requests");
  }

  @Test
  void aLibraryThatComesLaterIsInstalledThoughNoManifestChanged() throws IOException {
    Files.writeString(
        project.resolve("package.json"),
        "{\"dependencies\":{\"react\":\"^18.0.0\",\"zod\":\"^3.0.0\"}}");
    var first = ecosystems.read(project);
    assertThat(first)
        .filteredOn(l -> l.name().equals("zod"))
        .extracting(Lib::installed)
        .containsExactly(false);
    var modules = project.resolve("node_modules");
    var stamp = Files.getLastModifiedTime(modules);
    var zod = Files.createDirectories(modules.resolve("zod"));
    Files.writeString(zod.resolve("package.json"), "{\"name\":\"zod\",\"version\":\"3.23.8\"}");
    Files.setLastModifiedTime(modules, stamp);
    assertThat(ecosystems.read(project))
        .filteredOn(l -> l.name().equals("zod"))
        .extracting(Lib::installed)
        .containsExactly(true);
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void aGoThatHangsIsStoppedAndTheDefaultsServe() throws IOException {
    var go = project.resolve("go");
    Files.writeString(go, "#!/bin/sh\nsleep 30\n");
    go.toFile().setExecutable(true);
    long start = System.nanoTime();
    var env = Ecosystems.GoEnv.ask(Optional.of(go), project, Duration.ofMillis(300));
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    assertThat(env.modCache()).isNotNull();
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void goEnvIsRead() throws IOException {
    var go = project.resolve("go");
    Files.writeString(go, "#!/bin/sh\necho /cache/mod\necho /sdk/go\n");
    go.toFile().setExecutable(true);
    var env = Ecosystems.GoEnv.ask(Optional.of(go), project, Duration.ofSeconds(10));
    assertThat(env.modCache()).isEqualTo(Path.of("/cache/mod"));
    assertThat(env.root()).contains(Path.of("/sdk/go"));
  }

  @Test
  void aFolderOfNoEcosystemHasNoLibraries() throws IOException {
    var empty = Files.createDirectories(project.resolve("plain"));
    assertThat(ecosystems.read(empty)).isEmpty();
  }
}
