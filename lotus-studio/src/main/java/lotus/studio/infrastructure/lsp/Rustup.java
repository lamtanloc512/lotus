package lotus.studio.infrastructure.lsp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rustup's proxies: {@code ~/.cargo/bin/rust-analyzer} is often a link to {@code rustup} that
 * starts a toolchain's own program and fails at once when no toolchain has that component. Such a
 * program counts as installed only when the active toolchain under {@code RUSTUP_HOME} holds it
 * (any toolchain when none is known to be active), so the server is fetched or offered for install
 * instead of failing silently. Reads files only: it runs where programs are looked up, on the UI
 * thread.
 *
 * <p>Contract: a program is a proxy only when it is {@code rustup} itself under another name: a
 * symbolic link to it, a hard link to it, or (as on Windows, where proxies may be copies) a file of
 * one of rustup's proxy names with rustup's size. Any other program, beside rustup or not, runs as
 * found.
 */
final class Rustup {

  private Rustup() {}

  /** The names rustup installs its proxies under. */
  private static final Set<String> PROXIES =
      Set.of(
          "cargo",
          "rustc",
          "rustdoc",
          "rustfmt",
          "cargo-fmt",
          "cargo-clippy",
          "clippy-driver",
          "rust-analyzer",
          "rust-gdb",
          "rust-gdbgui",
          "rust-lldb",
          "rls",
          "cargo-miri");

  private static final Pattern DEFAULT =
      Pattern.compile("(?m)^\\s*default_toolchain\\s*=\\s*\"([^\"]+)\"");

  /** Where rustup keeps its toolchains: {@code RUSTUP_HOME}, else {@code ~/.rustup}. */
  static Path home() {
    var set = System.getenv("RUSTUP_HOME");
    return set != null && !set.isBlank()
        ? Path.of(set)
        : Path.of(System.getProperty("user.home")).resolve(".rustup");
  }

  /**
   * Whether {@code program} runs: it is not a rustup proxy, or the active toolchain in {@code
   * rustupHome} ({@code RUSTUP_TOOLCHAIN}, else the default in its {@code settings.toml}) has a
   * program of its name.
   */
  static boolean runs(Path program, Path rustupHome) {
    return !proxy(program)
        || installed(
            program.getFileName().toString(),
            rustupHome,
            active(System.getenv("RUSTUP_TOOLCHAIN"), settings(rustupHome)));
  }

  /** As {@link #runs(Path, Path)}, with {@code toolchain} the active one when known. */
  static boolean runs(Path program, Path rustupHome, Optional<String> toolchain) {
    return !proxy(program) || installed(program.getFileName().toString(), rustupHome, toolchain);
  }

  /** Whether {@code program} is rustup under another name: a link to it, or its copy. */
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
    for (var name : new String[] {"rustup", "rustup.exe", "rustup.cmd", "rustup.bat"}) {
      var rustup = program.resolveSibling(name);
      if (Files.isRegularFile(rustup) && same(program, rustup)) {
        return true;
      }
    }
    return false;
  }

  private static boolean same(Path program, Path rustup) {
    try {
      return Files.isSameFile(program, rustup)
          || PROXIES.contains(bare(program)) && Files.size(program) == Files.size(rustup);
    } catch (IOException e) {
      return false;
    }
  }

  /**
   * The active toolchain's name: {@code override} (the {@code RUSTUP_TOOLCHAIN} variable) when set,
   * else the {@code default_toolchain} of {@code settings} (rustup's {@code settings.toml}).
   */
  static Optional<String> active(String override, String settings) {
    if (override != null && !override.isBlank()) {
      return Optional.of(override.strip());
    }
    var m = DEFAULT.matcher(settings);
    return m.find() ? Optional.of(m.group(1)) : Optional.empty();
  }

  private static String settings(Path rustupHome) {
    try {
      return Files.readString(rustupHome.resolve("settings.toml"));
    } catch (IOException | RuntimeException e) {
      return "";
    }
  }

  private static boolean installed(String name, Path rustupHome, Optional<String> toolchain) {
    try (var toolchains = Files.list(rustupHome.resolve("toolchains"))) {
      var all = toolchains.toList();
      var chosen =
          toolchain
              .map(t -> all.stream().filter(d -> names(d, t)).toList())
              .filter(l -> !l.isEmpty())
              .orElse(all);
      return chosen.stream().anyMatch(t -> Files.isRegularFile(t.resolve("bin").resolve(name)));
    } catch (IOException e) {
      return false;
    }
  }

  private static boolean names(Path dir, String toolchain) {
    var name = dir.getFileName().toString();
    return name.equals(toolchain) || name.startsWith(toolchain + "-");
  }

  private static String bare(Path p) {
    var name = p.getFileName() == null ? "" : p.getFileName().toString();
    var lower = name.toLowerCase(Locale.ROOT);
    for (var suffix : List.of(".exe", ".cmd", ".bat", ".ps1")) {
      if (lower.endsWith(suffix)) {
        return lower.substring(0, lower.length() - suffix.length());
      }
    }
    return lower;
  }
}
