package lotus.studio.infrastructure.lsp;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Which server serves a TypeScript project. TypeScript 7 and later answer the protocol themselves
 * ({@code tsc --lsp --stdio}) and ship no {@code tsserver.js}, without which {@code
 * typescript-language-server} refuses to start; older ones need that bridge. The project's
 * TypeScript is the nearest {@code node_modules/typescript} at or above its folder, as Node finds
 * it, else the one the {@code tsc} on the search path belongs to.
 *
 * <p>{@link #speaks} and {@link #commands} are pure; {@link #installed} and {@link #version} read
 * the disk, for the shell ({@code LspClients}) to call when it starts a server. Laws in {@code
 * TypeScriptsLawsTest}.
 */
final class TypeScripts {

  /** TypeScript's own server, as a command whose program is found on the search path. */
  static final List<String> NATIVE = List.of("tsc", "--lsp", "--stdio");

  private TypeScripts() {}

  /**
   * Whether TypeScript {@code version} serves the protocol itself: a major version of 7 or more.
   */
  static boolean speaks(String version) {
    int end = 0;
    while (end < version.length() && Character.isDigit(version.charAt(end))) {
      end++;
    }
    return end > 0 && end < 4 && Integer.parseInt(version, 0, end, 10) >= 7;
  }

  /**
   * {@code commands} for a project whose TypeScript is {@code version}: {@link #NATIVE} first for 7
   * and later, run from the project's own {@code tsc} when it has one; left out for older versions
   * or none found.
   */
  static List<List<String>> commands(
      List<List<String>> commands, Optional<String> version, Optional<Path> ownTsc) {
    var others = commands.stream().filter(c -> !c.equals(NATIVE)).toList();
    if (version.isEmpty() || !speaks(version.get())) {
      return others;
    }
    var out = new ArrayList<List<String>>();
    var tsc = new ArrayList<>(NATIVE);
    ownTsc.ifPresent(t -> tsc.set(0, t.toString()));
    out.add(List.copyOf(tsc));
    out.addAll(others);
    return List.copyOf(out);
  }

  /**
   * The package folder of the TypeScript a project in {@code folder} uses; {@code tscOnPath} is the
   * search path's.
   */
  static Optional<Path> installed(Path folder, Optional<Path> tscOnPath) {
    for (var dir = folder.toAbsolutePath().normalize(); dir != null; dir = dir.getParent()) {
      var own = dir.resolve("node_modules").resolve("typescript");
      if (Files.isRegularFile(own.resolve("package.json"))) {
        return Optional.of(own);
      }
    }
    try {
      if (tscOnPath.isPresent()) {
        var bin = tscOnPath.get().toRealPath().getParent();
        if (bin != null) {
          // the POSIX layout: a link in a bin folder to ../lib/node_modules/typescript/bin/tsc,
          // so the package is the bin folder's parent
          if (bin.getParent() != null
              && Files.isRegularFile(bin.getParent().resolve("package.json"))) {
            return Optional.of(bin.getParent());
          }
          // the Windows (and pnpm) layout: a shim beside node_modules, tsc.cmd in the same
          // folder as the package (npm's global folder: %APPDATA%\npm\tsc.cmd next to
          // node_modules\typescript)
          var beside = bin.resolve("node_modules").resolve("typescript");
          if (Files.isRegularFile(beside.resolve("package.json"))) {
            return Optional.of(beside);
          }
        }
      }
    } catch (IOException e) {
      return Optional.empty();
    }
    return Optional.empty();
  }

  /**
   * The project's own {@code tsc} beside the {@code installed} package, if npm linked one: the bare
   * name, or a Windows shim of it ({@code tsc.cmd}, {@code tsc.bat}, {@code tsc.ps1}).
   */
  static Optional<Path> ownTsc(Path installed) {
    var parent = installed.getParent();
    if (parent == null || !parent.getFileName().toString().equals("node_modules")) {
      return Optional.empty();
    }
    var bin = parent.resolve(".bin");
    for (var name : List.of("tsc", "tsc.cmd", "tsc.bat", "tsc.ps1")) {
      var tsc = bin.resolve(name);
      if (Files.isRegularFile(tsc) && Files.isExecutable(tsc)) {
        return Optional.of(tsc);
      }
    }
    return Optional.empty();
  }

  /**
   * The version named by the {@code package.json} in {@code installed}; empty when it cannot be
   * read.
   */
  static Optional<String> version(Path installed) {
    try {
      var root = JsonParser.parseString(Files.readString(installed.resolve("package.json")));
      var v = root.isJsonObject() ? root.getAsJsonObject().get("version") : null;
      return v != null && v.isJsonPrimitive() ? Optional.of(v.getAsString()) : Optional.empty();
    } catch (IOException | RuntimeException e) {
      return Optional.empty();
    }
  }
}
