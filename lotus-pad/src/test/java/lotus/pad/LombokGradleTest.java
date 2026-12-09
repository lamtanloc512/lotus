package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.pad.lsp.Archive;
import lotus.pad.lsp.LspClients;
import lotus.pad.lsp.ManagedServers;
import lotus.pad.lsp.ServerSources;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lombok given to jdtls as its agent, fetched and checked; the Gradle server read from Open VSX and
 * started from it.
 */
class LombokGradleTest {

  private static final ServerSources.Target MAC = new ServerSources.Target(Platform.MAC, true);
  private static final Path JAR = Path.of("/home/.lotuspad/servers/lombok/1.18.48/lombok.jar");
  private static final String AGENT = "-javaagent:" + JAR;

  private Path home;
  private FakeNet net;
  private ManagedServers servers;

  @BeforeTry
  void folder() throws IOException {
    home = Files.createTempDirectory("lombok").toRealPath();
    net = new FakeNet();
    servers =
        new ManagedServers(
            home,
            net,
            (c, d, e) -> {
              throw new IOException("no processes in this test");
            },
            MAC,
            Path.of("/jdk/bin/java"));
  }

  @AfterTry
  void clean() {
    ManagedServers.delete(home);
  }

  @Provide
  Arbitrary<List<String>> commands() {
    var word =
        Arbitraries.of(
            "java",
            "-Xmx1G",
            "-Dfile.encoding=UTF-8",
            "--add-modules=ALL-SYSTEM",
            "-configuration",
            "/c",
            "-jar",
            "/plugins/launcher.jar");
    return word.list().ofMinSize(1).ofMaxSize(8);
  }

  @Property
  void theAgentIsAddedOnceAndBeforeTheJarWhateverTheCommand(
      @ForAll("commands") List<String> command) {
    var once = LspClients.withLombok(command, JAR);
    assertThat(LspClients.withLombok(once, JAR)).as("idempotent").isEqualTo(once);
    assertThat(once.stream().filter(a -> a.contains("-javaagent:")).count()).isLessThanOrEqualTo(1);
    int jar = command.indexOf("-jar");
    if (jar > 0) {
      assertThat(once.indexOf(AGENT)).isEqualTo(jar);
      assertThat(once.subList(once.indexOf(AGENT) + 1, once.size()))
          .isEqualTo(command.subList(jar, command.size()));
    }
  }

  @Example
  void theJdtlsScriptTakesTheAgentAsAJvmArgumentAndAnotherServerIsLeftAlone() {
    assertThat(LspClients.withLombok(List.of("/opt/homebrew/bin/jdtls"), JAR))
        .containsExactly("/opt/homebrew/bin/jdtls", "--jvm-arg=" + AGENT);
    assertThat(LspClients.withLombok(List.of("/usr/bin/other-server", "--stdio"), JAR))
        .containsExactly("/usr/bin/other-server", "--stdio");
  }

  /** A Windows jdtls (.exe/.cmd/.bat from the search path) is the jdtls script too. */
  @Example
  void aWindowsJdtlsTakesTheAgentAsAJvmArgument() {
    for (var name : List.of("jdtls.exe", "jdtls.cmd", "jdtls.bat", "JDTLS.EXE")) {
      var program = "C:/Users/me/bin/" + name;
      assertThat(LspClients.withLombok(List.of(program), JAR))
          .containsExactly(program, "--jvm-arg=" + AGENT);
    }
  }

  private void publishLombok(byte[] jar, String sha1) {
    net.page(
        ServerSources.LOMBOK_VERSIONS.toString(),
        "<metadata><versioning><versions><version>1.18.46</version><version>1.18.48</version>"
            + "<version>1.18.49-edge</version></versions></versioning></metadata>");
    var url = "https://repo1.maven.org/maven2/org/projectlombok/lombok/1.18.48/lombok-1.18.48.jar";
    net.file(url, jar);
    net.page(url + ".sha1", sha1);
  }

  private static String sha1(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
  }

  @Example
  void lombokIsFetchedOnceCheckedAndKept() throws Exception {
    var jar = "a jar".getBytes(StandardCharsets.UTF_8);
    publishLombok(jar, sha1(jar) + "  lombok-1.18.48.jar\n");
    var got = servers.lombok();
    assertThat(got)
        .hasValueSatisfying(p -> {
          assertThat(p).endsWith(Path.of("lombok", "1.18.48", "lombok.jar"));
          assertThat(p).hasBinaryContent(jar);
        });
    net.pages.clear();
    net.files.clear();
    assertThat(servers.lombok()).as("kept: no network the second time").isEqualTo(got);
  }

  @Example
  void aLombokThatDoesNotMatchItsSumIsNotKept() throws Exception {
    publishLombok(
        "tampered".getBytes(StandardCharsets.UTF_8),
        sha1("the real one".getBytes(StandardCharsets.UTF_8)));
    assertThat(servers.lombok()).isEmpty();
    try (var list = Files.list(home.resolve(".lotuspad/servers/lombok"))) {
      assertThat(list.toList()).as("nothing partial is named like a version").isEmpty();
    }
  }

  static final String OPEN_VSX =
      """
      {"version": "3.18.0", "files": {
        "download": "https://open-vsx.org/api/vscjava/vscode-gradle/3.18.0/file/vscjava.vscode-gradle-3.18.0.vsix",
        "sha256": "https://open-vsx.org/api/vscjava/vscode-gradle/3.18.0/file/vscjava.vscode-gradle-3.18.0.sha256"}}
      """;

  @Example
  void gradleTakesOpenVsxsPackageAndItsSum() {
    var r = ServerSources.gradle(OPEN_VSX);
    assertThat(r.version()).isEqualTo("3.18.0");
    assertThat(r.artifact().url().toString()).endsWith("vscjava.vscode-gradle-3.18.0.vsix");
    assertThat(r.artifact().format()).isEqualTo(Archive.Format.ZIP);
    assertThat(r.artifact().sumUrl())
        .hasValueSatisfying(u -> assertThat(u.toString()).endsWith(".sha256"));
  }

  @Example
  void gradleStartsFromItsServerJarAndNotOnWindows() {
    var source = ServerSources.of("gradle").orElseThrow();
    var dir = Path.of("/s/gradle/3.18.0");
    var whole =
        new ServerSources.Installation(
            dir,
            List.of("extension/lib/gradle-server.jar", "extension/lib/gradle-language-server.jar"),
            Optional.empty());
    assertThat(ServerSources.command(source, MAC, whole, Path.of("/jdk/bin/java")))
        .hasValue(
            List.of(
                Path.of("/jdk/bin/java").toString(),
                "-Djava.awt.headless=true",
                "-Dapple.awt.UIElement=true",
                "-Xmx512m",
                "-cp",
                dir.resolve("extension/lib/gradle-server.jar").toString(),
                "com.microsoft.gradle.GradleLanguageServer"));
    var half =
        new ServerSources.Installation(
            dir, List.of("extension/lib/gradle-language-server.jar"), Optional.empty());
    assertThat(ServerSources.command(source, MAC, half, Path.of("/jdk/bin/java"))).isEmpty();
    assertThat(
            ServerSources.command(
                source,
                new ServerSources.Target(Platform.WINDOWS, false),
                whole,
                Path.of("/jdk/bin/java")))
        .isEmpty();
    assertThat(ServerSources.BUILT_IN).contains("gradle");
  }
}
