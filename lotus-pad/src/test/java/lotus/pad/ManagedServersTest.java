package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.GZIPOutputStream;
import lotus.api.Platform;
import lotus.pad.lsp.Archive;
import lotus.pad.lsp.Checksum;
import lotus.pad.lsp.Managed;
import lotus.pad.lsp.ManagedServers;
import lotus.pad.lsp.ServerSources;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Fetching a server into {@code ~/.lotuspad/servers} with the network faked: the sum is checked
 * before anything is unpacked, a failed install leaves the previous version usable, nothing partial
 * is ever named like a version.
 */
class ManagedServersTest {

  private static final ServerSources.Target MAC = new ServerSources.Target(Platform.MAC, true);
  private static final Path JAVA = Path.of("/jdk/bin/java");

  private Path home;
  private FakeNet net;
  private ManagedServers servers;

  @BeforeTry
  void folder() throws IOException {
    home = Files.createTempDirectory("managed").toRealPath();
    net = new FakeNet();
    servers =
        new ManagedServers(
            home,
            net,
            (c, d, e) -> {
              throw new IOException("no processes in this test");
            },
            MAC,
            JAVA);
  }

  @AfterTry
  void clean() {
    ManagedServers.delete(home);
  }

  private Path java() {
    return home.resolve(".lotuspad/servers/java");
  }

  private List<String> names(Path dir) throws IOException {
    try (var list = Files.list(dir)) {
      return list.map(p -> p.getFileName().toString()).sorted().toList();
    }
  }

  @Example
  void anInstallDownloadsChecksUnpacksAndMovesIntoPlace() throws IOException {
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v1"));
    var phases = new ArrayList<Managed.Phase>();
    var version =
        servers.install(
            "java",
            p -> {
              if (phases.isEmpty() || phases.getLast() != p.phase()) {
                phases.add(p.phase());
              }
            });
    assertThat(version).isEqualTo("1.64.0-202612022318");
    assertThat(phases)
        .containsExactly(
            Managed.Phase.LOOKING,
            Managed.Phase.DOWNLOADING,
            Managed.Phase.VERIFYING,
            Managed.Phase.UNPACKING,
            Managed.Phase.FINISHING);
    assertThat(servers.installed("java")).contains("1.64.0-202612022318");
    assertThat(names(java())).containsExactly(".lock", "1.64.0-202612022318");
    var command = servers.command("java").orElseThrow();
    assertThat(command.getFirst()).isEqualTo("/jdk/bin/java");
    assertThat(command)
        .contains(
            java()
                .resolve("1.64.0-202612022318/plugins/org.eclipse.equinox.launcher_1.7.0.jar")
                .toString(),
            java().resolve("1.64.0-202612022318/config_mac_arm").toString());
    assertThat(java().resolve("1.64.0-202612022318").resolve(ManagedServers.MARKER))
        .hasContent("1.64.0-202612022318");
  }

  @Example
  void aChecksumMismatchNeverInstallsAndNothingIsUnpacked() throws IOException {
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v1"));
    var name = "jdt-language-server-1.64.0-202612022318.tar.gz";
    net.page(
        "https://download.eclipse.org/jdtls/snapshots/" + name + ".sha256",
        "0".repeat(64) + "  " + name + "\n");
    assertThatThrownBy(() -> servers.install("java", p -> {}))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("checksum mismatch");
    assertThat(servers.installed("java")).isEmpty();
    assertThat(servers.command("java")).isEmpty();
    assertThat(names(java())).containsExactly(".lock");
  }

  @Example
  void aSumFileThatIsNotASumFailsTheInstall() throws IOException {
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v1"));
    net.page(
        "https://download.eclipse.org/jdtls/snapshots/jdt-language-server-1.64.0-202612022318.tar.gz.sha256",
        "<html>maintenance</html>");
    assertThatThrownBy(() -> servers.install("java", p -> {}))
        .hasMessageContaining("holds no SHA-256 sum");
    assertThat(servers.installed("java")).isEmpty();
  }

  @Example
  void aFailedUpdateLeavesThePreviousVersionUsable() throws IOException {
    net.jdtls("1.63.0-202610191322", FakeNet.jdtlsTar("v1"));
    servers.install("java", p -> {});
    var before = servers.command("java").orElseThrow();
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v2"));
    net.page(
        "https://download.eclipse.org/jdtls/snapshots/jdt-language-server-1.64.0-202612022318.tar.gz.sha256",
        "f".repeat(64));
    assertThatThrownBy(() -> servers.install("java", p -> {})).isInstanceOf(IOException.class);
    assertThat(servers.installed("java")).contains("1.63.0-202610191322");
    assertThat(servers.command("java")).contains(before);
    assertThat(Files.exists(Path.of(before.get(before.indexOf("-jar") + 1)))).isTrue();
    assertThat(names(java())).containsExactly(".lock", "1.63.0-202610191322");
  }

  @Example
  void aCutDownloadLeavesThePreviousVersionUsableAndNoPartialFile() throws IOException {
    net.jdtls("1.63.0-202610191322", FakeNet.jdtlsTar("v1"));
    servers.install("java", p -> {});
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v2"));
    net.cutAfter = 100;
    assertThatThrownBy(() -> servers.install("java", p -> {})).hasMessageContaining("ended early");
    assertThat(servers.installed("java")).contains("1.63.0-202610191322");
    assertThat(names(java())).containsExactly(".lock", "1.63.0-202610191322");
  }

  @Example
  void anUpdateReplacesTheOldVersion() throws IOException {
    net.jdtls("1.63.0-202610191322", FakeNet.jdtlsTar("v1"));
    servers.install("java", p -> {});
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v2"));
    assertThat(servers.install("java", p -> {})).isEqualTo("1.64.0-202612022318");
    assertThat(servers.installed("java")).contains("1.64.0-202612022318");
    assertThat(names(java())).containsExactly(".lock", "1.64.0-202612022318");
    assertThat(servers.command("java").orElseThrow())
        .anyMatch(a -> a.contains("1.64.0-202612022318"));
  }

  @Example
  void theNewestVersionAlreadyInstalledIsNotFetchedAgain() throws IOException {
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v1"));
    servers.install("java", p -> {});
    assertThat(net.downloads()).isEqualTo(1);
    servers.install("java", p -> {});
    assertThat(net.downloads()).isEqualTo(1);
  }

  @Example
  void anArchiveThatEscapesIsRefusedEvenWithAValidSum() throws IOException {
    net.jdtls("1.64.0-202612022318", new Archives.Tar().file("../escaped.txt", "bad"));
    assertThatThrownBy(() -> servers.install("java", p -> {})).isInstanceOf(Archive.Unsafe.class);
    assertThat(home.resolve(".lotuspad/servers/escaped.txt")).doesNotExist();
    assertThat(home.resolve(".lotuspad/escaped.txt")).doesNotExist();
    assertThat(servers.installed("java")).isEmpty();
    assertThat(names(java())).containsExactly(".lock");
  }

  @Example
  void aPackageThatLacksTheLauncherIsNotInstalled() throws IOException {
    net.jdtls("1.64.0-202612022318", new Archives.Tar().file("README", "nothing here"));
    assertThatThrownBy(() -> servers.install("java", p -> {}))
        .hasMessageContaining("lacks what starts the server");
    assertThat(servers.installed("java")).isEmpty();
  }

  @Example
  void aCrashedInstallsWorkFolderIsClearedAtTheNextInstall() throws IOException {
    Files.createDirectories(java().resolve(".work-123/tree"));
    Files.writeString(java().resolve(".work-123/tree/partial"), "half");
    assertThat(servers.installed("java")).isEmpty();
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v1"));
    servers.install("java", p -> {});
    assertThat(names(java())).containsExactly(".lock", "1.64.0-202612022318");
  }

  @Example
  void aFolderWithoutTheMarkerIsNotAnInstall() throws IOException {
    Files.createDirectories(java().resolve("9.9.9/plugins"));
    assertThat(servers.installed("java")).isEmpty();
    assertThat(servers.command("java")).isEmpty();
  }

  @Example
  void removingDeletesEveryVersion() throws IOException {
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v1"));
    servers.install("java", p -> {});
    servers.remove("java");
    assertThat(servers.installed("java")).isEmpty();
    assertThat(java()).doesNotExist();
    assertThatThrownBy(() -> servers.remove("../x")).isInstanceOf(IOException.class);
  }

  @Example
  void twoInstallsAtOnceFetchOnce() throws Exception {
    net.jdtls("1.64.0-202612022318", FakeNet.jdtlsTar("v1"));
    net.pause = 150;
    var pool = Executors.newFixedThreadPool(2);
    var start = new CountDownLatch(1);
    var results = new ArrayList<Future<String>>();
    for (int i = 0; i < 2; i++) {
      results.add(
          pool.submit(() -> {
            start.await();
            return servers.install("java", p -> {});
          }));
    }
    start.countDown();
    for (var r : results) {
      assertThat(r.get()).isEqualTo("1.64.0-202612022318");
    }
    pool.shutdown();
    assertThat(net.downloads()).isEqualTo(1);
  }

  @Example
  void aBinaryIsInstalledFromItsReleaseAndStartsFromItsPath() throws Exception {
    var gz = new ByteArrayOutputStream();
    try (var z = new GZIPOutputStream(gz)) {
      z.write("ELF".getBytes(StandardCharsets.UTF_8));
    }
    var sum = Checksum.of(gz.toByteArray()).hex();
    net.page(
        "https://api.github.com/repos/rust-lang/rust-analyzer/releases/latest",
        """
        {"tag_name": "2026-11-30", "assets": [{"name": "rust-analyzer-aarch64-apple-darwin.gz",
        "browser_download_url": "https://github.com/rust-lang/rust-analyzer/releases/download/2026-11-30/rust-analyzer-aarch64-apple-darwin.gz",
        "digest": "sha256:%s"}]}\
        """
            .formatted(sum));
    net.file(
        "https://github.com/rust-lang/rust-analyzer/releases/download/2026-11-30/rust-analyzer-aarch64-apple-darwin.gz",
        gz.toByteArray());
    assertThat(servers.install("rust", p -> {})).isEqualTo("2026-11-30");
    var command = servers.command("rust").orElseThrow();
    assertThat(command)
        .containsExactly(
            home.resolve(".lotuspad/servers/rust/2026-11-30/rust-analyzer").toString());
    assertThat(Files.isExecutable(Path.of(command.getFirst()))).isTrue();
    net.page(
        "https://api.github.com/repos/rust-lang/rust-analyzer/releases/latest",
        """
        {"tag_name": "2026-12-07", "assets": []}\
        """);
    assertThat(servers.installed("rust")).contains("2026-11-30");
    assertThatThrownBy(() -> servers.latest("rust")).isInstanceOf(IOException.class);
  }

  @Example
  void aDigestThatDoesNotMatchStopsABinary() throws Exception {
    var gz = new ByteArrayOutputStream();
    try (var z = new GZIPOutputStream(gz)) {
      z.write("ELF".getBytes(StandardCharsets.UTF_8));
    }
    net.page(
        "https://api.github.com/repos/rust-lang/rust-analyzer/releases/latest",
        """
        {"tag_name": "2026-11-30", "assets": [{"name": "rust-analyzer-aarch64-apple-darwin.gz",
        "browser_download_url": "https://github.com/rust-lang/rust-analyzer/releases/download/2026-11-30/rust-analyzer-aarch64-apple-darwin.gz",
        "digest": "sha256:%s"}]}\
        """
            .formatted("1".repeat(64)));
    net.file(
        "https://github.com/rust-lang/rust-analyzer/releases/download/2026-11-30/rust-analyzer-aarch64-apple-darwin.gz",
        gz.toByteArray());
    assertThatThrownBy(() -> servers.install("rust", p -> {}))
        .hasMessageContaining("checksum mismatch");
    assertThat(servers.installed("rust")).isEmpty();
  }

  @Example
  void metalsIsFetchedThroughCoursierAndItsClassPathKeptRelative() throws Exception {
    var launcher = "launcher".getBytes(StandardCharsets.UTF_8);
    net.page(
        "https://repo1.maven.org/maven2/org/scalameta/metals_2.13/maven-metadata.xml",
        "<version>1.6.8</version><version>1.6.9</version><version>2.0.0-RC1</version>");
    net.page(
        "https://api.github.com/repos/coursier/coursier/releases/latest",
        """
        {"tag_name": "v2.1.27", "assets": [{"name": "coursier",
        "browser_download_url": "https://github.com/coursier/coursier/releases/download/v2.1.27/coursier",
        "digest": "sha256:%s"}]}\
        """
            .formatted(Checksum.of(launcher).hex()));
    net.file("https://github.com/coursier/coursier/releases/download/v2.1.27/coursier", launcher);
    var seen = new ArrayList<List<String>>();
    var env = new ArrayList<Map<String, String>>();
    servers =
        new ManagedServers(
            home,
            net,
            (command, dir, e) -> {
              seen.add(command);
              env.add(e);
              var cache = Path.of(e.get("COURSIER_CACHE"));
              var jar = cache.resolve("https/repo1.maven.org/metals_2.13-1.6.9.jar");
              var lib = cache.resolve("https/repo1.maven.org/scala-library-2.13.16.jar");
              Files.createDirectories(jar.getParent());
              Files.writeString(jar, "m");
              Files.writeString(lib, "l");
              return "Resolving...\n" + jar + File.pathSeparator + lib + "\n";
            },
            MAC,
            JAVA);
    assertThat(servers.install("scala", p -> {})).isEqualTo("1.6.9");
    assertThat(seen).hasSize(1);
    assertThat(seen.getFirst())
        .contains("-jar", "fetch", "--classpath", "org.scalameta:metals_2.13:1.6.9");
    assertThat(env.getFirst()).containsKey("COURSIER_CACHE");
    var dir = home.resolve(".lotuspad/servers/scala/1.6.9");
    assertThat(dir.resolve("classpath.txt"))
        .hasContent(
            "cache/https/repo1.maven.org/metals_2.13-1.6.9.jar\n"
                + "cache/https/repo1.maven.org/scala-library-2.13.16.jar");
    var command = servers.command("scala").orElseThrow();
    assertThat(command).contains("scala.meta.metals.Main");
    assertThat(command.get(command.indexOf("-cp") + 1))
        .contains(dir.resolve("cache/https/repo1.maven.org/metals_2.13-1.6.9.jar").toString());
    assertThat(Files.exists(dir.resolve("cache/https/repo1.maven.org/metals_2.13-1.6.9.jar")))
        .isTrue();
  }

  @Example
  void aCoursierFailureInstallsNothing() throws Exception {
    var launcher = "launcher".getBytes(StandardCharsets.UTF_8);
    net.page(
        "https://repo1.maven.org/maven2/org/scalameta/metals_2.13/maven-metadata.xml",
        "<version>1.6.9</version>");
    net.page(
        "https://api.github.com/repos/coursier/coursier/releases/latest",
        """
        {"tag_name": "v2.1.27", "assets": [{"name": "coursier",
        "browser_download_url": "https://github.com/coursier/coursier/releases/download/v2.1.27/coursier",
        "digest": "sha256:%s"}]}\
        """
            .formatted(Checksum.of(launcher).hex()));
    net.file("https://github.com/coursier/coursier/releases/download/v2.1.27/coursier", launcher);
    assertThatThrownBy(() -> servers.install("scala", p -> {}))
        .hasMessageContaining("no processes");
    assertThat(servers.installed("scala")).isEmpty();
    assertThat(
            Files.list(home.resolve(".lotuspad/servers/scala"))
                .map(p -> p.getFileName().toString())
                .toList())
        .containsExactly(".lock");
  }

  @Example
  void theJavaTheAppRunsOnIsFoundEvenWhenItsRuntimeHasNoBinFolder() {
    var home = Path.of("/Applications/Lotuspad.app/Contents");
    var launcher = Path.of("/Applications/Lotuspad.app/Contents/MacOS/Lotuspad");
    // a JDK: java.home/bin/java
    assertThat(
            ManagedServers.ownJava(
                Path.of("/jdk"),
                Optional.of("/jdk/bin/java"),
                p -> p.equals(Path.of("/jdk/bin/java")),
                false))
        .isEqualTo(Path.of("/jdk/bin/java"));
    // the packaged app: no bin, the launcher is the java
    assertThat(
            ManagedServers.ownJava(
                home, Optional.of(launcher.toString()), p -> p.equals(launcher), false))
        .isEqualTo(launcher);
    // neither: the path that would have been, so the failure names it
    assertThat(ManagedServers.ownJava(home, Optional.empty(), p -> false, false))
        .isEqualTo(home.resolve("bin/java"));
    assertThat(
            ManagedServers.ownJava(Path.of("C:/jdk"), Optional.empty(), p -> false, true)
                .getFileName()
                .toString())
        .isEqualTo("java.exe");
    // this very process
    assertThat(Files.isExecutable(ManagedServers.ownJava())).isTrue();
  }

  @Example
  void aLanguageWithoutASourceCannotBeInstalled() {
    assertThatThrownBy(() -> servers.install("python", p -> {}))
        .hasMessageContaining("cannot install a python server");
    assertThatThrownBy(() -> servers.latest("python")).isInstanceOf(IOException.class);
  }
}
