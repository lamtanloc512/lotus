package lotus.studio.infrastructure.lsp;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lotus.api.Platform;
import lotus.core.Report;
import lotus.process.Programs;

/**
 * Where programs are found: the user's shell {@code PATH}, as a terminal has it, then this
 * process's, then where package and version managers put programs. An app started from the Dock
 * gets neither the shell's {@code PATH} nor what {@code ~/.zshrc} adds to it (nvm, fnm, volta,
 * asdf, mise...), so it is read once from an interactive login shell, as VS Code does. The pure
 * parts ({@link #between}, {@link #known}) are separate from the reading ({@link #ofLoginShell}).
 */
public final class SearchPath {

  private SearchPath() {}

  /**
   * What the shell prints around its environment, so the noise an interactive shell prints is
   * ignored.
   */
  static final String MARK = "__LOTUSPAD_ENV__";

  /** The text between the first two {@link #MARK}s of {@code output}, if there are two. */
  static Optional<String> between(String output) {
    int a = output.indexOf(MARK);
    if (a < 0) {
      return Optional.empty();
    }
    int b = output.indexOf(MARK, a + MARK.length());
    return b < 0 ? Optional.empty() : Optional.of(output.substring(a + MARK.length(), b));
  }

  /**
   * The folders package managers and installers put programs in on {@code platform}, under {@code
   * home}, given what each node version folder holds: nvm's versions newest first. On Windows,
   * where an installer adds its folder only to the user's saved {@code PATH}, which a running app
   * does not see: Claude Code's ({@code %USERPROFILE%\.local\bin}), Codex's ({@code
   * %LOCALAPPDATA%\Programs\OpenAI\Codex\bin}), npm's global one ({@code %APPDATA%\npm}), Cargo's,
   * Go's and Bun's; a variable {@code env} lacks names no folder. Pure.
   *
   * @param env the environment, read for {@code LOCALAPPDATA} and {@code APPDATA} on Windows
   * @param nvm the names of the folders in {@code ~/.nvm/versions/node} ({@code v22.1.0}...)
   */
  static List<String> known(
      Platform platform, Map<String, String> env, String home, List<String> nvm) {
    if (platform == Platform.WINDOWS) {
      var out = new ArrayList<String>();
      out.add(home + "\\.local\\bin");
      Optional.ofNullable(env.get("LOCALAPPDATA"))
          .filter(v -> !v.isBlank())
          .ifPresent(v -> out.add(v + "\\Programs\\OpenAI\\Codex\\bin"));
      Optional.ofNullable(env.get("APPDATA"))
          .filter(v -> !v.isBlank())
          .ifPresent(v -> out.add(v + "\\npm"));
      out.addAll(List.of(home + "\\.cargo\\bin", home + "\\go\\bin", home + "\\.bun\\bin"));
      // where the other Windows managers put programs, each named by the variable that names
      // it (a variable the environment lacks names no folder)
      Optional.ofNullable(env.get("ProgramFiles"))
          .filter(v -> !v.isBlank())
          .ifPresent(v -> {
            out.add(v + "\\nodejs");
            out.add(v + "\\Git\\bin");
            out.add(v + "\\Git\\cmd");
          });
      var chocolatey = env.get("ChocolateyInstall");
      if (chocolatey != null && !chocolatey.isBlank()) {
        out.add(chocolatey + "\\bin");
      } else {
        Optional.ofNullable(env.get("ProgramData"))
            .filter(v -> !v.isBlank())
            .ifPresent(v -> out.add(v + "\\chocolatey\\bin"));
      }
      var scoop = env.get("SCOOP");
      out.add((scoop != null && !scoop.isBlank() ? scoop : home + "\\scoop") + "\\shims");
      var volta = env.get("VOLTA_HOME");
      if (volta != null && !volta.isBlank()) {
        out.add(volta + "\\bin");
      } else {
        Optional.ofNullable(env.get("LOCALAPPDATA"))
            .filter(v -> !v.isBlank())
            .ifPresent(v -> out.add(v + "\\Volta\\bin"));
      }
      var pnpm = env.get("PNPM_HOME");
      if (pnpm != null && !pnpm.isBlank()) {
        out.add(pnpm);
      } else {
        Optional.ofNullable(env.get("LOCALAPPDATA"))
            .filter(v -> !v.isBlank())
            .ifPresent(v -> out.add(v + "\\pnpm"));
      }
      Optional.ofNullable(env.get("NVM_HOME")).filter(v -> !v.isBlank()).ifPresent(out::add);
      Optional.ofNullable(env.get("NVM_SYMLINK")).filter(v -> !v.isBlank()).ifPresent(out::add);
      Optional.ofNullable(env.get("LOCALAPPDATA"))
          .filter(v -> !v.isBlank())
          .ifPresent(v -> {
            out.add(v + "\\Yarn\\bin");
            out.add(v + "\\mise\\shims");
            out.add(v + "\\Microsoft\\WinGet\\Links");
          });
      out.add(home + "\\.deno\\bin");
      return out;
    }
    var out = new ArrayList<String>();
    out.addAll(
        List.of(
            "/opt/homebrew/bin",
            "/usr/local/bin",
            home + "/.local/bin",
            home + "/.volta/bin",
            home + "/.npm-global/bin",
            home + "/.bun/bin",
            home + "/Library/pnpm",
            home + "/.local/share/pnpm",
            home + "/.yarn/bin",
            home + "/.asdf/shims",
            home + "/.local/share/mise/shims",
            home + "/.local/share/fnm/aliases/default/bin",
            home + "/Library/Application Support/fnm/aliases/default/bin",
            home + "/.cargo/bin",
            home + "/go/bin",
            "/opt/local/bin"));
    nvm.stream()
        .filter(n -> n.startsWith("v"))
        .sorted(Comparator.comparing(SearchPath::version).reversed())
        .forEach(n -> out.add(home + "/.nvm/versions/node/" + n + "/bin"));
    out.addAll(List.of("/usr/bin", "/bin", "/usr/sbin", "/sbin"));
    return out;
  }

  /** {@code v22.1.0} as a number that sorts versions: 22 001 000. */
  static long version(String name) {
    long v = 0;
    var parts = name.replaceFirst("^v", "").split("\\.");
    for (int i = 0; i < 3; i++) {
      long n = 0;
      if (i < parts.length) {
        try {
          n = Math.min(999, Long.parseLong(parts[i].replaceAll("\\D.*", "")));
        } catch (NumberFormatException e) {
          n = 0;
        }
      }
      v = v * 1000 + n;
    }
    return v;
  }

  /** {@code dirs} as a {@code PATH} value. */
  public static String join(List<Path> dirs) {
    return String.join(File.pathSeparator, dirs.stream().map(Path::toString).toList());
  }

  /**
   * The program {@code name} in the first of {@code dirs} that has it, as {@link Programs#find}.
   */
  static Optional<Path> find(List<Path> dirs, String name) {
    return Programs.find(dirs, name);
  }

  /**
   * The folders to search, reading the login shell's {@code PATH}; slow (up to seconds): call it
   * once.
   */
  public static List<Path> ofLoginShell() {
    return merged(printedByLoginShell());
  }

  /**
   * What an interactive login shell prints as its {@code PATH}, if it prints it. Slow: it runs the
   * user's shell setup. On Windows there is no such shell: what a new terminal gets is the
   * machine's and then the user's saved {@code PATH} from the registry, which an app started from
   * the desktop does not inherit (the desktop's own environment is the one from when it started),
   * so that saved {@code PATH} is read instead.
   */
  public static Optional<String> printedByLoginShell() {
    if (Platform.current() == Platform.WINDOWS) {
      var env = windowsEnvironment();
      return env.isEmpty()
          ? Optional.empty()
          : Optional.ofNullable(env.get("Path")).filter(p -> !p.isBlank());
    }
    var shell = Optional.ofNullable(System.getenv("SHELL")).orElse("/bin/zsh");
    var env = shell(shell, "-i", "-l").or(() -> shell(shell, "-l")).map(SearchPath::variables);
    env.map(SearchPath::kept).ifPresent(e -> login = e);
    return env.map(e -> e.get("PATH")).filter(p -> !p.isBlank());
  }

  /** The machine's saved environment key, where installers save the machine {@code PATH}. */
  private static final String MACHINE_ENV =
      "HKLM\\SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Environment";

  /** The user's saved environment key, where installers save the user's {@code PATH}. */
  private static final String USER_ENV = "HKCU\\Environment";

  /**
   * The variables Windows saved for new processes ({@link #MACHINE_ENV} then {@link #USER_ENV},
   * expanded), as the login shell's on other platforms: kept in {@link #login} for commands that
   * must find what a terminal finds. Empty when the registry cannot be read.
   */
  private static Map<String, String> windowsEnvironment() {
    var env = windowsEnvironmentOf(regQuery(MACHINE_ENV), regQuery(USER_ENV), System.getenv());
    if (!env.isEmpty()) {
      login = kept(env);
    }
    return env;
  }

  /** What {@code reg query key} prints, or {@code ""} when it cannot be asked. */
  private static String regQuery(String key) {
    try {
      var p =
          new ProcessBuilder("reg", "query", key)
              .redirectError(ProcessBuilder.Redirect.DISCARD)
              .start();
      p.getOutputStream().close();
      var out = new ByteArrayOutputStream();
      var reader =
          Thread.ofVirtual()
              .start(() -> {
                try (var in = p.getInputStream()) {
                  in.transferTo(out);
                } catch (IOException e) {
                  // reg went away
                }
              });
      if (!p.waitFor(5, TimeUnit.SECONDS)) {
        Programs.killForcibly(p);
        return "";
      }
      reader.join(1000);
      return out.toString(inputEncoding());
    } catch (IOException e) {
      return "";
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return "";
    }
  }

  /**
   * The encoding {@code reg} writes in: the platform encoding this process argues in, else UTF-8.
   */
  private static Charset inputEncoding() {
    try {
      return Charset.forName(System.getProperty("sun.jnu.encoding", "UTF-8"));
    } catch (RuntimeException e) {
      return StandardCharsets.UTF_8;
    }
  }

  /**
   * The variables {@code reg query} printouts name: {@code NAME REG_EXPAND_SZ value} lines, the
   * name and type as the first two fields, the value the rest of the line (spaces and {@code =}
   * hold). A name given twice keeps its last value. Pure.
   */
  static Map<String, String> registryVariables(String output) {
    var out = new HashMap<String, String>();
    for (var line : output.lines().toList()) {
      var parts = line.strip().split("\\s+", 3);
      if (parts.length == 3 && parts[1].startsWith("REG_") && !parts[0].startsWith("HKEY")) {
        out.put(parts[0], parts[2]);
      }
    }
    return Map.copyOf(out);
  }

  /** The value the variable {@code name} (any case) holds in {@code env}, if it holds one. Pure. */
  private static Optional<String> named(Map<String, String> env, String name) {
    for (var e : env.entrySet()) {
      if (e.getKey().equalsIgnoreCase(name)) {
        return Optional.ofNullable(e.getValue());
      }
    }
    return Optional.empty();
  }

  /**
   * {@code value} with each {@code %NAME%} replaced by what {@code env} holds for it (any case),
   * again and again while a replacement names another variable, at most eight rounds; a name {@code
   * env} does not hold stays as written. Pure.
   */
  static String expandWindows(String value, Map<String, String> env) {
    var out = value;
    for (int round = 0; round < 8; round++) {
      var next = new StringBuilder();
      boolean changed = false;
      for (int i = 0; i < out.length(); ) {
        if (out.charAt(i) == '%') {
          int end = out.indexOf('%', i + 1);
          if (end > i + 1) {
            var replaced = named(env, out.substring(i + 1, end));
            if (replaced.isPresent()) {
              next.append(replaced.get());
              changed = true;
              i = end + 1;
              continue;
            }
          }
        }
        next.append(out.charAt(i));
        i++;
      }
      out = next.toString();
      if (!changed) {
        break;
      }
    }
    return out;
  }

  /**
   * What a new Windows process inherits: the machine variables then the user's (the user's replace
   * the machine's under the same name), every value expanded against {@code env} and those
   * variables, and {@code Path} the machine's then the user's, joined with {@code ;}. Pure.
   */
  static Map<String, String> windowsEnvironmentOf(
      String machine, String user, Map<String, String> env) {
    var machineVars = registryVariables(machine);
    var userVars = registryVariables(user);
    var base = new HashMap<String, String>();
    env.forEach((k, v) -> base.put(k.toUpperCase(Locale.ROOT), v));
    machineVars.forEach((k, v) -> base.put(k.toUpperCase(Locale.ROOT), v));
    userVars.forEach((k, v) -> base.put(k.toUpperCase(Locale.ROOT), v));
    var out = new HashMap<String, String>();
    machineVars.forEach((k, v) -> {
      if (named(userVars, k).isEmpty()) {
        out.put(k, expandWindows(v, base));
      }
    });
    userVars.forEach((k, v) -> out.put(k, expandWindows(v, base)));
    var paths =
        Stream.of(named(machineVars, "Path"), named(userVars, "Path"))
            .flatMap(Optional::stream)
            .map(p -> expandWindows(p, base).strip())
            .filter(p -> !p.isBlank())
            .toList();
    if (!paths.isEmpty()) {
      out.put("Path", String.join(";", paths));
    }
    return Map.copyOf(out);
  }

  /**
   * The variables the interactive login shell set, as {@link #printedByLoginShell} last read them,
   * without those that belong to that one shell ({@link #kept}); none until it has answered. A
   * command run by a shell that is not interactive ({@code zsh -lc}) needs them: such a shell does
   * not read {@code ~/.zshrc}, where SDKMAN, nvm or pyenv set {@code JAVA_HOME} and {@code PATH}.
   * Kept in memory only, never on disk: a shell's setup often exports tokens.
   */
  public static Map<String, String> loginEnvironment() {
    return login;
  }

  private static volatile Map<String, String> login = Map.of();

  /** The variables of one shell process, which another process must not take from it. */
  static final Set<String> OWN =
      Set.of(
          "_",
          "PWD",
          "OLDPWD",
          "SHLVL",
          "TERM",
          "COLORTERM",
          "TERM_PROGRAM",
          "TERM_PROGRAM_VERSION",
          "TERM_SESSION_ID",
          "ITERM_SESSION_ID",
          "LC_TERMINAL",
          "LC_TERMINAL_VERSION",
          "ZDOTDIR",
          "PS1",
          "PS2");

  /** {@code env} without the variables {@link #OWN} names. Pure. */
  static Map<String, String> kept(Map<String, String> env) {
    var out = new HashMap<>(env);
    out.keySet().removeAll(OWN);
    return Map.copyOf(out);
  }

  /**
   * The variables {@code env -0} printed: {@code NAME=value} entries ended by NUL, a value holding
   * any character but NUL; an entry with no {@code =} or an empty name is left out, and a name
   * given twice keeps its last value. Pure.
   */
  static Map<String, String> variables(String printed) {
    var out = new HashMap<String, String>();
    for (var entry : printed.split("\0")) {
      int eq = entry.indexOf('=');
      if (eq > 0) {
        out.put(entry.substring(0, eq), entry.substring(eq + 1));
      }
    }
    return Map.copyOf(out);
  }

  /**
   * The folders to search without waiting for a shell: this process's {@code PATH} and where
   * package and version managers put programs. Reads a few folders; never runs a program.
   */
  public static List<Path> immediate() {
    return merged(Optional.empty());
  }

  /**
   * {@code current} refreshed: what a new terminal gets now (on Windows the saved registry {@code
   * PATH}, read anew; elsewhere {@link #immediate}, which never runs a program), then {@code
   * current}'s folders, each once. For looking again for a program installed since launch, in a
   * folder this launch did not name.
   */
  public static List<Path> refreshed(List<Path> current) {
    var dirs = new LinkedHashSet<Path>();
    if (Platform.current() == Platform.WINDOWS) {
      dirs.addAll(merged(printedByLoginShell()));
    } else {
      dirs.addAll(immediate());
    }
    dirs.addAll(current);
    return List.copyOf(dirs);
  }

  /**
   * {@code printed} (a shell's {@code PATH}), then this process's {@code PATH}, then {@link #known}
   * places.
   */
  private static List<Path> merged(Optional<String> printed) {
    var dirs = new LinkedHashSet<String>();
    printed.ifPresent(p -> dirs.addAll(List.of(p.split(File.pathSeparator))));
    dirs.addAll(
        List.of(Optional.ofNullable(System.getenv("PATH")).orElse("").split(File.pathSeparator)));
    var home = System.getProperty("user.home");
    var nvm = new ArrayList<String>();
    try (var list = Files.list(Path.of(home, ".nvm", "versions", "node"))) {
      list.forEach(p -> nvm.add(p.getFileName().toString()));
    } catch (IOException | RuntimeException e) {
      // no nvm
    }
    dirs.addAll(known(Platform.current(), System.getenv(), home, nvm));
    var out = new ArrayList<Path>();
    for (var d : dirs) {
      if (!d.isBlank()) {
        try {
          out.add(Path.of(d));
        } catch (RuntimeException e) {
          // not a path on this system
        }
      }
    }
    return out;
  }

  /** {@code dirs} as the lines of the file that keeps them between launches. */
  static String print(List<Path> dirs) {
    return dirs.stream()
        .map(Path::toString)
        .filter(d -> !d.contains("\n"))
        .collect(Collectors.joining("\n", "", "\n"));
  }

  /**
   * The folders {@code text} lists, one a line; lines that are blank or not a path are left out.
   */
  static List<Path> parse(String text) {
    var out = new ArrayList<Path>();
    for (var line : text.split("\n")) {
      if (!line.isBlank()) {
        try {
          out.add(Path.of(line));
        } catch (RuntimeException e) {
          // not a path on this system
        }
      }
    }
    return out;
  }

  /**
   * The folders to search at launch: what the last launch kept in {@code cache} first, then what
   * this launch's own environment and {@link #known} places add, at once; with nothing kept, what
   * the login shell prints if it prints it within {@code wait}, else {@link #immediate}. The shell
   * took 1.3 s here and can take 20 s when its setup hangs, and the window waited for it. The shell
   * is still asked every launch, and its answer is kept for the next one, so a changed {@code PATH}
   * from the shell is seen one launch late, while a folder this launch's environment or the known
   * places name is searched at once (a kept list alone would freeze both).
   *
   * @param cache where the last answer is kept
   * @param asking asks the login shell for its {@code PATH}; runs on another thread
   * @param wait how long the caller waits for the shell
   */
  public static List<Path> startup(Path cache, Supplier<Optional<String>> asking, Duration wait) {
    var kept = Optional.<List<Path>>empty();
    try {
      kept = Optional.of(parse(Files.readString(cache))).filter(l -> !l.isEmpty());
    } catch (IOException | RuntimeException e) {
      // none kept yet
    }
    var before = kept;
    var answer = new CompletableFuture<Optional<List<Path>>>();
    Thread.ofPlatform()
        .daemon()
        .name("lotuspad-login-path")
        .start(() -> {
          var printed = asking.get();
          var fresh =
              printed.map(p ->
                  merged(
                      Optional.of(p))); // a shell that said nothing must not replace what was kept
          fresh.filter(f -> !before.equals(Optional.of(f))).ifPresent(f -> keep(cache, f));
          answer.complete(fresh);
        });
    if (kept.isPresent()) {
      var dirs = new LinkedHashSet<>(kept.get());
      dirs.addAll(immediate());
      return List.copyOf(dirs);
    }
    try {
      var fresh = answer.get(wait.toMillis(), TimeUnit.MILLISECONDS);
      if (fresh.isPresent()) {
        return fresh.get();
      }
    } catch (TimeoutException e) {
      Report.line(
          "the login shell did not print its PATH within "
              + wait.toMillis()
              + " ms; starting with the usual places");
    } catch (ExecutionException e) {
      Report.line("could not read the login shell's PATH: " + e.getCause());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return kept.orElseGet(SearchPath::immediate);
  }

  private static void keep(Path cache, List<Path> dirs) {
    try {
      Files.createDirectories(cache.getParent());
      var part = cache.resolveSibling(cache.getFileName() + ".part");
      Files.writeString(part, print(dirs));
      Files.move(part, cache, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException e) {
      Report.line("could not keep the search path in " + cache + ": " + e.getMessage());
    }
  }

  /**
   * The environment that {@code shell flags -c} prints with {@code env -0}, if it prints it within
   * ten seconds.
   */
  private static Optional<String> shell(String shell, String... flags) {
    var command = new ArrayList<String>();
    command.add(shell);
    command.addAll(List.of(flags));
    command.addAll(List.of("-c", "printf '%s' " + MARK + "; command env -0; printf '%s' " + MARK));
    try {
      var p = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
      p.getOutputStream().close(); // an interactive shell that asks something gets nothing
      var out = new ByteArrayOutputStream();
      var reader =
          Thread.ofVirtual()
              .start(() -> {
                try (var in = p.getInputStream()) {
                  in.transferTo(out);
                } catch (IOException e) {
                  // the shell went away
                }
              });
      if (!p.waitFor(10, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        return Optional.empty();
      }
      reader.join(1000);
      return between(out.toString(StandardCharsets.UTF_8)).filter(s -> !s.isBlank());
    } catch (IOException e) {
      return Optional.empty();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    }
  }
}
