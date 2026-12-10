package lotus.studio.infrastructure.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RustupTest {

  @TempDir Path dir;

  private Path executable(Path file) throws IOException {
    Files.createDirectories(file.getParent());
    Files.writeString(file, "#!/bin/sh\nexit 0\n");
    if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
      Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
    }
    return file;
  }

  @Test
  void aLinkToRustupWithNoToolchainHoldingItDoesNotRun() throws IOException {
    var bin = dir.resolve("cargo/bin");
    executable(bin.resolve("rustup"));
    var proxy = Files.createSymbolicLink(bin.resolve("rust-analyzer"), Path.of("rustup"));
    executable(dir.resolve("rustup/toolchains/stable/bin/cargo"));

    assertThat(Rustup.proxy(proxy)).isTrue();
    assertThat(Rustup.runs(proxy, dir.resolve("rustup"))).isFalse();
    assertThat(Rustup.runs(proxy, dir.resolve("no-rustup-here"))).isFalse();
  }

  @Test
  void aLinkToRustupRunsOnceAToolchainHasTheComponent() throws IOException {
    var bin = dir.resolve("cargo/bin");
    executable(bin.resolve("rustup"));
    var proxy = Files.createSymbolicLink(bin.resolve("rust-analyzer"), Path.of("rustup"));
    executable(dir.resolve("rustup/toolchains/stable/bin/rust-analyzer"));

    assertThat(Rustup.runs(proxy, dir.resolve("rustup"))).isTrue();
  }

  @Test
  void aCopyOfRustupUnderAProxyNameCountsAsAProxyAsOnWindows() throws IOException {
    var bin = dir.resolve("cargo/bin");
    var rustup = executable(bin.resolve("rustup.exe"));
    var copy = Files.copy(rustup, bin.resolve("rust-analyzer.exe"));

    assertThat(Rustup.proxy(copy)).isTrue();
    assertThat(Rustup.runs(copy, dir.resolve("rustup"), Optional.empty())).isFalse();
  }

  @Test
  void aHardLinkToRustupCountsAsAProxy() throws IOException {
    var bin = dir.resolve("cargo/bin");
    var rustup = executable(bin.resolve("rustup"));
    var link = Files.createLink(bin.resolve("rust-analyzer"), rustup);

    assertThat(Rustup.proxy(link)).isTrue();
  }

  @Test
  void aRealProgramBesideRustupIsNoProxy() throws IOException {
    var bin = dir.resolve("cargo/bin");
    executable(bin.resolve("rustup"));
    var taplo = bin.resolve("taplo");
    Files.writeString(taplo, "a real program, installed by cargo install");
    var exe = Files.writeString(bin.resolve("taplo.exe"), "#!/bin/sh\nexit 0\n");
    var analyzer = Files.writeString(bin.resolve("rust-analyzer"), "a downloaded rust-analyzer");

    assertThat(Rustup.proxy(taplo)).isFalse();
    assertThat(Rustup.proxy(exe)).as("same size, not a proxy name").isFalse();
    assertThat(Rustup.proxy(analyzer)).as("a proxy name, not rustup").isFalse();
    assertThat(Rustup.runs(taplo, dir.resolve("rustup"), Optional.empty())).isTrue();
  }

  @Test
  void theActiveToolchainDecides() throws IOException {
    var bin = dir.resolve("cargo/bin");
    executable(bin.resolve("rustup"));
    var proxy = Files.createSymbolicLink(bin.resolve("rust-analyzer"), Path.of("rustup"));
    var home = dir.resolve("rustup");
    executable(home.resolve("toolchains/nightly-aarch64-apple-darwin/bin/rust-analyzer"));
    executable(home.resolve("toolchains/stable-aarch64-apple-darwin/bin/cargo"));

    assertThat(Rustup.runs(proxy, home, Optional.of("stable"))).isFalse();
    assertThat(Rustup.runs(proxy, home, Optional.of("nightly"))).isTrue();
    assertThat(Rustup.runs(proxy, home, Optional.of("beta"))).as("not installed: any").isTrue();
    assertThat(Rustup.runs(proxy, home, Optional.empty())).isTrue();
  }

  @Test
  void theActiveToolchainIsTheVariableElseTheDefault() {
    var settings = "version = \"12\"\ndefault_toolchain = \"stable-aarch64-apple-darwin\"\n";
    assertThat(Rustup.active(null, settings)).contains("stable-aarch64-apple-darwin");
    assertThat(Rustup.active("nightly", settings)).contains("nightly");
    assertThat(Rustup.active("", "version = \"12\"\n")).isEmpty();
  }

  @Test
  void aProgramAwayFromRustupRunsAsFound() throws IOException {
    var program = executable(dir.resolve("usr/bin/rust-analyzer"));
    var rustup = executable(dir.resolve("cargo/bin/rustup"));

    assertThat(Rustup.proxy(program)).isFalse();
    assertThat(Rustup.runs(program, dir.resolve("rustup"))).isTrue();
    assertThat(Rustup.proxy(rustup)).as("rustup itself").isFalse();
  }
}
