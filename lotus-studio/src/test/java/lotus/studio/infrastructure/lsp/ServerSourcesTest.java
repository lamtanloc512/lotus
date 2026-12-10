package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * What the publishers print, read: sums, versions, assets for each machine, and the commands that
 * start the servers.
 */
class ServerSourcesTest {

  private static final ServerSources.Target MAC = new ServerSources.Target(Platform.MAC, true);
  private static final String SUM =
      "b0320fd46b88189a76accfdb67524616395b6481a05c3cc4d7590e5fe312865b";

  static final String KOTLIN =
      """
      {"tag_name": "kotlin-lsp/v271.3588.0", "body": "### v271.3588.0\\n- Includes the server.\\n  * [Download for macOS-x64](https://download.jetbrains.com/language-server/kotlin-server/271.3588.0/kotlin-server-0.0.162-mac-amd64.vsix)&nbsp;|&nbsp;[SHA-256 checksum](https://download.jetbrains.com/language-server/kotlin-server/271.3588.0/kotlin-server-0.0.162-mac-amd64.vsix.sha256)\\n  * [Download for macOS-arm64](https://download.jetbrains.com/language-server/kotlin-server/271.3588.0/kotlin-server-0.0.162-mac-aarch64.vsix)&nbsp;|&nbsp;[SHA-256 checksum](https://download.jetbrains.com/language-server/kotlin-server/271.3588.0/kotlin-server-0.0.162-mac-aarch64.vsix.sha256)\\n  * [Download for Linux-x64](https://download.jetbrains.com/language-server/kotlin-server/271.3588.0/kotlin-server-0.0.162-linux-amd64.vsix)\\n- Standalone\\n  * [Download for macOS-arm64](https://download.jetbrains.com/language-server/kotlin-server/271.3588.0/kotlin-server-271.3588.0-aarch64.sit)", "assets": []}
      """;

  static final String RUST =
      """
      {"tag_name": "2026-11-30", "assets": [
        {"name": "rust-analyzer-aarch64-apple-darwin.gz", "browser_download_url": "https://github.com/rust-lang/rust-analyzer/releases/download/2026-11-30/rust-analyzer-aarch64-apple-darwin.gz", "digest": "sha256:117f70bf115bb3a280606e1b38d72ebf3782c8ba47d1ed1c71c58d302c2f047a"},
        {"name": "rust-analyzer-x86_64-unknown-linux-gnu.gz", "browser_download_url": "https://github.com/rust-lang/rust-analyzer/releases/download/2026-11-30/rust-analyzer-x86_64-unknown-linux-gnu.gz", "digest": "sha256:15adb90cfe2abc96b96806de31f644e3230cc47e632c3da9af1912d0f53f1ba7"},
        {"name": "rust-analyzer-x86_64-pc-windows-msvc.zip", "browser_download_url": "https://github.com/rust-lang/rust-analyzer/releases/download/2026-11-30/rust-analyzer-x86_64-pc-windows-msvc.zip", "digest": null}]}
      """;

  static final String COURSIER =
      """
      {"tag_name": "v2.1.27", "assets": [
        {"name": "coursier", "browser_download_url": "https://github.com/coursier/coursier/releases/download/v2.1.27/coursier", "digest": "sha256:3ca246c74dd46225cc9c1e708a06a50529aa0b554cd5bff93324bf5e6fe065a6"}]}
      """;

  static final String METALS =
      """
      <metadata><versioning><latest>2.0.0-RC1</latest><release>2.0.0-RC1</release><versions>
      <version>1.6.8</version><version>1.6.9</version><version>2.0.0-M18</version><version>2.0.0-RC1</version>
      </versions></versioning></metadata>
      """;

  @Example
  void jdtlsNamesItsTarballAndItsSumFile() {
    var r = ServerSources.jdtls("jdt-language-server-1.64.0-202612022318.tar.gz\n");
    assertThat(r.version()).isEqualTo("1.64.0-202612022318");
    assertThat(r.artifact().url())
        .isEqualTo(
            URI.create(
                "https://download.eclipse.org/jdtls/snapshots/jdt-language-server-1.64.0-202612022318.tar.gz"));
    assertThat(r.artifact().sumUrl()).contains(URI.create(r.artifact().url() + ".sha256"));
    assertThat(r.artifact().format()).isEqualTo(Archive.Format.TAR_GZ);
    assertThatThrownBy(() -> ServerSources.jdtls("<html>moved</html>"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Example
  void metalsTakesTheNewestStableVersionAndCoursierToFetchIt() {
    assertThat(ServerSources.newestStable(METALS)).isEqualTo("1.6.9");
    var r = ServerSources.metals(METALS, COURSIER);
    assertThat(r.version()).isEqualTo("1.6.9");
    assertThat(r.coursier()).contains("org.scalameta:metals_2.13:1.6.9");
    assertThat(r.artifact().format()).isEqualTo(Archive.Format.RAW);
    assertThat(r.artifact().sum())
        .contains(new Checksum("3ca246c74dd46225cc9c1e708a06a50529aa0b554cd5bff93324bf5e6fe065a6"));
  }

  @Example
  void onlyPreReleasesStillGiveAVersion() {
    assertThat(ServerSources.newestStable("<version>1.0.0-M1</version><version>1.0.0-M2</version>"))
        .isEqualTo("1.0.0-M2");
    assertThatThrownBy(() -> ServerSources.newestStable("<metadata/>"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Example
  void kotlinTakesThePackageForTheMachineAndItsSumFile() {
    var r = ServerSources.kotlin(KOTLIN, MAC);
    assertThat(r.version()).isEqualTo("271.3588.0");
    assertThat(r.artifact().file()).isEqualTo("kotlin-server-0.0.162-mac-aarch64.vsix");
    assertThat(r.artifact().format()).isEqualTo(Archive.Format.ZIP);
    assertThat(r.artifact().sumUrl()).contains(URI.create(r.artifact().url() + ".sha256"));
    var linux = ServerSources.kotlin(KOTLIN, new ServerSources.Target(Platform.LINUX, false));
    assertThat(linux.artifact().file()).endsWith("linux-amd64.vsix");
    assertThatThrownBy(
            () -> ServerSources.kotlin(KOTLIN, new ServerSources.Target(Platform.WINDOWS, false)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("-win-amd64.vsix");
  }

  @Example
  void rustAnalyzerTakesTheAssetAndItsDigest() {
    var r = ServerSources.rustAnalyzer(RUST, MAC);
    assertThat(r.version()).isEqualTo("2026-11-30");
    assertThat(r.artifact().format()).isEqualTo(Archive.Format.GZ);
    assertThat(r.artifact().sum().map(Checksum::hex))
        .contains("117f70bf115bb3a280606e1b38d72ebf3782c8ba47d1ed1c71c58d302c2f047a");
    assertThatThrownBy(
            () -> ServerSources.rustAnalyzer(RUST, new ServerSources.Target(Platform.LINUX, true)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("aarch64-unknown-linux-gnu");
  }

  @Example
  void aRateLimitedAnswerSaysSo() {
    assertThatThrownBy(
            () -> ServerSources.githubAsset("{\"message\": \"API rate limit exceeded\"}", "x"))
        .hasMessageContaining("rate limit");
  }

  @Example
  void latestReadsEachPublishersPagesAndFailsAsAnIoErrorWhenTheyAreWrong() throws Exception {
    ServerSources.Fetch fetch =
        uri ->
            switch (uri.toString()) {
              case "https://download.eclipse.org/jdtls/snapshots/latest.txt" ->
                  "jdt-language-server-1.64.0-202612022318.tar.gz";
              case "https://api.github.com/repos/Kotlin/kotlin-lsp/releases/latest" -> KOTLIN;
              default -> throw new IOException("offline");
            };
    assertThat(ServerSources.latestVersion(ServerSources.of("java").orElseThrow(), MAC, fetch))
        .isEqualTo("1.64.0-202612022318");
    assertThat(ServerSources.latestVersion(ServerSources.of("kotlin").orElseThrow(), MAC, fetch))
        .isEqualTo("271.3588.0");
    assertThatThrownBy(
            () -> ServerSources.latestVersion(ServerSources.of("rust").orElseThrow(), MAC, fetch))
        .isInstanceOf(IOException.class);
    ServerSources.Fetch garbage = uri -> "<html>captive portal</html>";
    assertThatThrownBy(() ->
            ServerSources.latestVersion(ServerSources.of("kotlin").orElseThrow(), MAC, garbage))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("Kotlin");
  }

  @Provide
  Arbitrary<String> pageVersions() {
    return Arbitraries.strings().ofMinLength(0).ofMaxLength(20);
  }

  @Property
  void whateverThePageSaysAVersionIsASafeFolderNameAndAnAddressIsHttps(
      @ForAll("pageVersions") String text) {
    try {
      var r = ServerSources.jdtls("jdt-language-server-" + text + ".tar.gz");
      assertThat(ServerSources.SAFE.matcher(r.version()).matches()).isTrue();
      assertThat(r.artifact().url().getScheme()).isEqualTo("https");
    } catch (IllegalArgumentException refused) {
      // a page that names no safe folder is refused: that is the law
    }
  }

  @Example
  void aVersionThatWouldLeaveTheFolderIsRefused() {
    var artifact =
        new ServerSources.Artifact(
            URI.create("https://example.org/a.zip"),
            "a.zip",
            Archive.Format.ZIP,
            Optional.empty(),
            Optional.empty());
    assertThatThrownBy(() -> new ServerSources.Release("../../etc", artifact))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ServerSources.Release(".hidden", artifact))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new ServerSources.Artifact(
                URI.create("http://example.org/a.zip"),
                "a.zip",
                Archive.Format.ZIP,
                Optional.empty(),
                Optional.empty()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new ServerSources.Artifact(
                URI.create("https://example.org/a.zip"),
                "../a.zip",
                Archive.Format.ZIP,
                Optional.empty(),
                Optional.empty()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static final Path DIR = Path.of("/h/.lotuspad/servers/java/1.64.0");
  private static final Path JAVA = Path.of("/jdk/bin/java");

  @Example
  void jdtlsStartsFromTheLauncherJarAndTheConfigOfTheMachine() {
    var files =
        List.of(
            "plugins/org.eclipse.equinox.launcher_1.7.0.v2026.jar",
            "plugins/other.jar",
            "config_mac/config.ini",
            "config_mac_arm/config.ini",
            "config_linux/config.ini",
            "features/f.jar");
    var cmd =
        ServerSources.command(
                ServerSources.of("java").orElseThrow(),
                MAC,
                new ServerSources.Installation(DIR, files, Optional.empty()),
                JAVA)
            .orElseThrow();
    assertThat(cmd.getFirst()).isEqualTo("/jdk/bin/java");
    assertThat(cmd)
        .contains(
            "-jar",
            DIR.resolve("plugins/org.eclipse.equinox.launcher_1.7.0.v2026.jar").toString(),
            "-configuration",
            DIR.resolve("config_mac_arm").toString());
    var intel =
        ServerSources.command(
                ServerSources.of("java").orElseThrow(),
                new ServerSources.Target(Platform.MAC, false),
                new ServerSources.Installation(DIR, files, Optional.empty()),
                JAVA)
            .orElseThrow();
    assertThat(intel).contains(DIR.resolve("config_mac").toString());
    assertThat(
            ServerSources.command(
                ServerSources.of("java").orElseThrow(),
                MAC,
                new ServerSources.Installation(DIR, List.of("plugins/x.jar"), Optional.empty()),
                JAVA))
        .isEmpty();
  }

  @Example
  void javaServersRunHeadlessSoTheyNeverShowInTheDock() {
    var jdtls =
        ServerSources.command(
                ServerSources.of("java").orElseThrow(),
                MAC,
                new ServerSources.Installation(
                    DIR,
                    List.of(
                        "plugins/org.eclipse.equinox.launcher_1.7.0.v2026.jar",
                        "config_mac/config.ini"),
                    Optional.empty()),
                JAVA)
            .orElseThrow();
    var metals =
        ServerSources.command(
                ServerSources.of("scala").orElseThrow(),
                MAC,
                new ServerSources.Installation(
                    DIR, List.of("classpath.txt"), Optional.of("cache/a.jar\n")),
                JAVA)
            .orElseThrow();
    for (var cmd : List.of(jdtls, metals)) {
      assertThat(cmd.subList(1, 1 + ServerSources.HEADLESS.size()))
          .isEqualTo(ServerSources.HEADLESS);
    }
  }

  @Example
  void metalsStartsFromItsClassPathFile() {
    var cmd =
        ServerSources.command(
                ServerSources.of("scala").orElseThrow(),
                MAC,
                new ServerSources.Installation(
                    DIR, List.of("classpath.txt"), Optional.of("cache/a.jar\ncache/b.jar\n")),
                JAVA)
            .orElseThrow();
    assertThat(cmd).contains("scala.meta.metals.Main", "-cp");
    assertThat(cmd.get(cmd.indexOf("-cp") + 1))
        .isEqualTo(DIR.resolve("cache/a.jar") + File.pathSeparator + DIR.resolve("cache/b.jar"));
    assertThat(
            ServerSources.command(
                ServerSources.of("scala").orElseThrow(),
                MAC,
                new ServerSources.Installation(DIR, List.of(), Optional.empty()),
                JAVA))
        .isEmpty();
  }

  @Example
  void kotlinAndTheBinariesStartFromTheirPrograms() {
    assertThat(
            ServerSources.command(
                ServerSources.of("kotlin").orElseThrow(),
                MAC,
                new ServerSources.Installation(
                    DIR, List.of("extension/server/bin/intellij-server"), Optional.empty()),
                JAVA))
        .contains(
            List.of(DIR.resolve("extension/server/bin/intellij-server").toString(), "--stdio"));
    assertThat(
            ServerSources.command(
                ServerSources.of("rust").orElseThrow(),
                MAC,
                new ServerSources.Installation(DIR, List.of("rust-analyzer"), Optional.empty()),
                JAVA))
        .contains(List.of(DIR.resolve("rust-analyzer").toString()));
    assertThat(
            ServerSources.command(
                ServerSources.of("c").orElseThrow(),
                MAC,
                new ServerSources.Installation(
                    DIR,
                    List.of("clangd_23.1.0/bin/clangd", "clangd_23.1.0/lib/x"),
                    Optional.empty()),
                JAVA))
        .contains(List.of(DIR.resolve("clangd_23.1.0/bin/clangd").toString()));
  }

  @Property
  void theClassPathSurvivesTheFolderMoving(@ForAll("jars") List<String> jars) {
    var from = Path.of("/tmp/work/tree");
    var to = Path.of("/home/me/.lotuspad/servers/scala/1.6.9");
    var cp = String.join(":", jars.stream().map(j -> from.resolve(j).toString()).toList());
    var relative = ServerSources.relativize(cp, from, ":");
    assertThat(relative.lines().map(l -> to.resolve(l).toString()).toList())
        .isEqualTo(jars.stream().map(j -> to.resolve(j).toString()).toList());
  }

  @Provide
  Arbitrary<List<String>> jars() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(6)
        .map(n -> "cache/https/" + n + "/" + n + ".jar")
        .list()
        .ofMinSize(1)
        .ofMaxSize(6);
  }

  @Example
  void aJarOutsideTheInstallFolderIsRefused() {
    assertThatThrownBy(
            () -> ServerSources.relativize("/elsewhere/a.jar", Path.of("/tmp/work/tree"), ":"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Example
  void javaScalaKotlinAndGradleAreBuiltIn() {
    assertThat(ServerSources.BUILT_IN).containsExactly("java", "scala", "kotlin", "gradle");
    assertThat(ServerSources.BUILT_IN).allMatch(id -> ServerSources.of(id).isPresent());
    assertThat(SUM).hasSize(64);
  }
}
