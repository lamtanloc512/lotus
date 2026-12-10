package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;
import lotus.studio.domain.lsp.ServerConfig;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Which server serves TypeScript: TypeScript 7 and later through its own {@code tsc --lsp}, older
 * ones through the bridge.
 */
class TypeScriptsLawsTest {

  private static final List<String> BRIDGE = List.of("typescript-language-server", "--stdio");

  @Property
  void fromSevenOnTypeScriptSpeaksTheProtocol(
      @ForAll @IntRange(max = 40) int major,
      @ForAll @IntRange(max = 99) int minor,
      @ForAll boolean preRelease) {
    var version = major + "." + minor + ".0" + (preRelease ? "-dev.20261201" : "");
    assertThat(TypeScripts.speaks(version)).isEqualTo(major >= 7);
  }

  @Example
  void aVersionThatIsNotOneSpeaksNothing() {
    assertThat(TypeScripts.speaks("")).isFalse();
    assertThat(TypeScripts.speaks("next")).isFalse();
    assertThat(TypeScripts.speaks("v7")).isFalse();
  }

  @Property
  void theNativeServerComesFirstOnlyForSevenAndLater(
      @ForAll @IntRange(max = 40) int major, @ForAll boolean local) {
    var own = Path.of("/p/node_modules/.bin/tsc");
    var tsc = local ? Optional.of(own) : Optional.<Path>empty();
    var commands =
        TypeScripts.commands(List.of(BRIDGE, TypeScripts.NATIVE), Optional.of(major + ".0.0"), tsc);
    if (major >= 7) {
      assertThat(commands.getFirst())
          .isEqualTo(List.of(local ? own.toString() : "tsc", "--lsp", "--stdio"));
      assertThat(commands).contains(BRIDGE).hasSize(2);
    } else {
      assertThat(commands).containsExactly(BRIDGE);
    }
  }

  @Example
  void noTypeScriptFoundLeavesTheBridge() {
    assertThat(
            TypeScripts.commands(
                List.of(BRIDGE, TypeScripts.NATIVE), Optional.empty(), Optional.empty()))
        .containsExactly(BRIDGE);
  }

  /** The project's own {@code tsc} may be a Windows shim ({@code tsc.cmd}) beside the package. */
  @Example
  void aWindowsShimIsTheProjectsOwnTsc() throws Exception {
    var dir = Files.createTempDirectory("ts7").toRealPath();
    var installed = Files.createDirectories(dir.resolve("node_modules/typescript"));
    Files.writeString(
        installed.resolve("package.json"), "{\"name\": \"typescript\", \"version\": \"7.0.2\"}");
    var shim = shim(Files.createDirectories(dir.resolve("node_modules/.bin")).resolve("tsc.cmd"));
    assertThat(TypeScripts.ownTsc(installed)).contains(shim);
    assertThat(TypeScripts.installed(dir, Optional.empty())).contains(installed);
  }

  /**
   * The global package beside a Windows shim (%APPDATA%\npm\tsc.cmd next to node_modules) is the
   * TypeScript the shim belongs to.
   */
  @Example
  void theGlobalPackageBesideAWindowsShimIsFound() throws Exception {
    var dir = Files.createTempDirectory("ts7").toRealPath();
    var npm = Files.createDirectories(dir.resolve("npm"));
    var shim = shim(npm.resolve("tsc.cmd"));
    var global = Files.createDirectories(npm.resolve("node_modules/typescript"));
    Files.writeString(
        global.resolve("package.json"), "{\"name\": \"typescript\", \"version\": \"7.0.2\"}");
    var project = Files.createDirectories(dir.resolve("project"));
    assertThat(TypeScripts.installed(project, Optional.of(shim))).contains(global);
  }

  @Example
  void aProjectsOwnTypeScriptWinsOverTheOneOnThePath() throws Exception {
    assumeTrue(posix());
    var dir = Files.createTempDirectory("ts7").toRealPath();
    var bin = Files.createDirectories(dir.resolve("bin"));
    var bridge = executable(bin.resolve("typescript-language-server"));
    var global = Files.createDirectories(dir.resolve("global/typescript"));
    Files.writeString(
        global.resolve("package.json"), "{\"name\": \"typescript\", \"version\": \"5.9.3\"}");
    var globalTsc = executable(Files.createDirectories(global.resolve("bin")).resolve("tsc"));
    Files.createSymbolicLink(bin.resolve("tsc"), globalTsc);
    var project = Files.createDirectories(dir.resolve("project"));
    var clients = new LspClients(List.of(bin), dir);
    var spec = LspClients.spec(project.resolve("main.ts")).orElseThrow();

    assertThat(clients.command(spec, ServerConfig.Entry.NONE, project))
        .contains(List.of(bridge.toString(), "--stdio"));

    var own = Files.createDirectories(project.resolve("node_modules/typescript"));
    Files.writeString(
        own.resolve("package.json"), "{\"name\": \"typescript\", \"version\": \"7.0.2\"}");
    var ownTsc =
        executable(Files.createDirectories(project.resolve("node_modules/.bin")).resolve("tsc"));
    var sub = Files.createDirectories(project.resolve("src"));

    assertThat(clients.command(spec, ServerConfig.Entry.NONE, sub))
        .contains(List.of(ownTsc.toString(), "--lsp", "--stdio"));
  }

  @Example
  void theTypeScriptOnThePathDecidesWhenTheProjectHasNone() throws Exception {
    assumeTrue(posix());
    var dir = Files.createTempDirectory("ts7").toRealPath();
    var bin = Files.createDirectories(dir.resolve("bin"));
    executable(bin.resolve("typescript-language-server"));
    var global = Files.createDirectories(dir.resolve("global/typescript"));
    Files.writeString(
        global.resolve("package.json"), "{\"name\": \"typescript\", \"version\": \"7.0.2\"}");
    var globalTsc = executable(Files.createDirectories(global.resolve("bin")).resolve("tsc"));
    Files.createSymbolicLink(bin.resolve("tsc"), globalTsc);
    var project = Files.createDirectories(dir.resolve("project"));
    var clients = new LspClients(List.of(bin), dir);
    var spec = LspClients.spec(project.resolve("main.ts")).orElseThrow();

    assertThat(clients.command(spec, ServerConfig.Entry.NONE, project))
        .contains(List.of(bin.resolve("tsc").toString(), "--lsp", "--stdio"));
  }

  private static boolean posix() throws Exception {
    return Files.createTempDirectory("probe")
        .getFileSystem()
        .supportedFileAttributeViews()
        .contains("posix");
  }

  /** A shim file, executable where the file system has executable bits. */
  private static Path shim(Path p) throws Exception {
    Files.writeString(p, "@echo off\r\n");
    if (posix()) {
      Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
    }
    return p;
  }

  private static Path executable(Path p) throws Exception {
    Files.writeString(p, "#!/bin/sh\n");
    Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
    return p;
  }
}
