package lotus.pad.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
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
  void aCopyBesideRustupCountsAsAProxyAsOnWindows() throws IOException {
    var bin = dir.resolve("cargo/bin");
    executable(bin.resolve("rustup.exe"));
    var copy = executable(bin.resolve("rust-analyzer.exe"));

    assertThat(Rustup.proxy(copy)).isTrue();
    assertThat(Rustup.runs(copy, dir.resolve("rustup"))).isFalse();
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
