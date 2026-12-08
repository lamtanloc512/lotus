package lotus.pad.lsp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Rustup's proxies: {@code ~/.cargo/bin/rust-analyzer} is often a link to {@code rustup} that
 * starts a toolchain's own program and fails at once when no toolchain has that component. Such a
 * program counts as installed only when some toolchain under {@code RUSTUP_HOME} holds it, so the
 * server is fetched or offered for install instead of failing silently. Reads files only: it runs
 * where programs are looked up, on the UI thread.
 *
 * <p>Contract: a program that is neither a link to {@code rustup} nor beside one runs as found.
 */
final class Rustup {

  private Rustup() {}

  /** Where rustup keeps its toolchains: {@code RUSTUP_HOME}, else {@code ~/.rustup}. */
  static Path home() {
    var set = System.getenv("RUSTUP_HOME");
    return set != null && !set.isBlank()
        ? Path.of(set)
        : Path.of(System.getProperty("user.home")).resolve(".rustup");
  }

  /**
   * Whether {@code program} runs: it is not a rustup proxy, or a toolchain in {@code rustupHome}
   * has a program of its name.
   */
  static boolean runs(Path program, Path rustupHome) {
    return !proxy(program) || installed(program.getFileName().toString(), rustupHome);
  }

  /**
   * Whether {@code program} may be a rustup proxy: a link to {@code rustup}, or a file beside one
   * (on Windows the proxies are copies, not links).
   */
  static boolean proxy(Path program) {
    if (bare(program).equals("rustup")) {
      return false;
    }
    try {
      if (bare(program.toRealPath()).equals("rustup")) {
        return true;
      }
    } catch (IOException e) {
      return false;
    }
    return Files.isRegularFile(program.resolveSibling("rustup"))
        || Files.isRegularFile(program.resolveSibling("rustup.exe"));
  }

  private static boolean installed(String name, Path rustupHome) {
    try (var toolchains = Files.list(rustupHome.resolve("toolchains"))) {
      return toolchains.anyMatch(t -> Files.isRegularFile(t.resolve("bin").resolve(name)));
    } catch (IOException e) {
      return false;
    }
  }

  private static String bare(Path p) {
    var name = p.getFileName() == null ? "" : p.getFileName().toString();
    var lower = name.toLowerCase(Locale.ROOT);
    return lower.endsWith(".exe") ? lower.substring(0, lower.length() - 4) : lower;
  }
}
