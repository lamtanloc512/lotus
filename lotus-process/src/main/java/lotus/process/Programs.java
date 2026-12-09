package lotus.process;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Finding a program in a list of folders. Pure functions of the platform's {@link Rules}, the
 * folders and the files they hold; the same lookup serves every caller that starts a program by
 * name (agents, language servers, git).
 *
 * <p>Laws: with {@link Rules#POSIX} the program is the bare name, the first folder that holds an
 * executable regular file of it wins. With {@link Rules#WINDOWS} a name without a listed extension
 * is tried with each extension of {@code PATHEXT} in turn, in each folder in turn; a name that
 * already ends in a listed extension is taken as it is. A {@code .cmd} or {@code .bat} program is
 * started through {@link #launch}: {@code cmd.exe /d /s /c} with every argument quoted, since a
 * bare {@link ProcessBuilder} launch of a shim forwards its arguments unquoted and loses the quotes
 * in them. {@link #kill} and {@link #killForcibly} end a process together with every process it
 * started (a shim's real program).
 *
 * <p>Why here: the module has no dependency but {@code java.base} and every module that starts a
 * process reads it.
 */
public final class Programs {

  private Programs() {}

  /** How programs are named and started on a platform. */
  public enum Rules {
    POSIX,
    WINDOWS;

    /** The rules of the machine this runs on. */
    public static Rules current() {
      return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
          ? WINDOWS
          : POSIX;
    }
  }

  /** What Windows uses when {@code PATHEXT} is not set. */
  public static final String DEFAULT_PATHEXT = ".COM;.EXE;.BAT;.CMD";

  /** The extensions in a {@code PATHEXT} value, in order; the default when it is null or blank. */
  public static List<String> extensions(String pathext) {
    var value = pathext == null || pathext.isBlank() ? DEFAULT_PATHEXT : pathext;
    var out = new LinkedHashSet<String>();
    for (var part : value.split(";")) {
      var e = part.strip();
      if (!e.isEmpty()) {
        out.add(e.startsWith(".") ? e : "." + e);
      }
    }
    return List.copyOf(out);
  }

  /** {@link #find(Rules, List, String, String)} on this machine's rules and its {@code PATHEXT}. */
  public static Optional<Path> find(List<Path> dirs, String name) {
    return find(Rules.current(), dirs, name, System.getenv("PATHEXT"));
  }

  /**
   * The program {@code name} in the first of {@code dirs} that holds it.
   *
   * @param pathext the {@code PATHEXT} value, used with {@link Rules#WINDOWS} only; null for the
   *     default
   */
  public static Optional<Path> find(Rules rules, List<Path> dirs, String name, String pathext) {
    Objects.requireNonNull(rules, "rules");
    Objects.requireNonNull(name, "name");
    if (name.isEmpty()) {
      return Optional.empty();
    }
    var names = candidates(rules, name, pathext);
    for (var dir : dirs) {
      for (var n : names) {
        var p = dir.resolve(n);
        if (Files.isRegularFile(p) && Files.isExecutable(p)) {
          return Optional.of(p);
        }
      }
    }
    return Optional.empty();
  }

  /** {@link #launch(Rules, List)} on this machine's rules. */
  public static List<String> launch(List<String> command) {
    return launch(Rules.current(), command);
  }

  /**
   * The command list to start {@code command} with: as it was, except a Windows {@code .cmd} or
   * {@code .bat} program, which a bare {@link ProcessBuilder} launch starts with its arguments
   * mangled (the shim forwards them unquoted, so embedded quotes are lost and one argument becomes
   * several). Such a program runs through {@code cmd.exe /d /s /c} with every argument quoted for
   * the C runtime, which the shim forwards intact. Pure.
   *
   * @param rules the platform's naming rules
   */
  public static List<String> launch(Rules rules, List<String> command) {
    Objects.requireNonNull(rules, "rules");
    Objects.requireNonNull(command, "command");
    if (rules != Rules.WINDOWS || command.isEmpty() || !batch(command.getFirst())) {
      return command;
    }
    var line = new StringBuilder();
    for (var arg : command) {
      if (!line.isEmpty()) {
        line.append(' ');
      }
      line.append(quote(arg));
    }
    return List.of("cmd.exe", "/d", "/s", "/c", "\"" + line + "\"");
  }

  private static boolean batch(String program) {
    var lower = program.toLowerCase(Locale.ROOT);
    return lower.endsWith(".cmd") || lower.endsWith(".bat");
  }

  /**
   * {@code arg} as one word of a Windows command line: quoted when it holds a space, a quote or a
   * command separator, with embedded quotes and the backslashes before them escaped as the C
   * runtime reads them. Pure.
   */
  static String quote(String arg) {
    if (!needsQuote(arg)) {
      return arg;
    }
    var out = new StringBuilder("\"");
    int backslashes = 0;
    for (int i = 0; i < arg.length(); i++) {
      char c = arg.charAt(i);
      if (c == '\\') {
        backslashes++;
        continue;
      }
      if (c == '"') {
        out.append("\\".repeat(backslashes * 2 + 1)).append('"');
      } else {
        out.append("\\".repeat(backslashes)).append(c);
      }
      backslashes = 0;
    }
    out.append("\\".repeat(backslashes * 2)).append('"');
    return out.toString();
  }

  private static boolean needsQuote(String arg) {
    if (arg.isEmpty()) {
      return true;
    }
    for (int i = 0; i < arg.length(); i++) {
      if (" \t\"&<>|^".indexOf(arg.charAt(i)) >= 0) {
        return true;
      }
    }
    return false;
  }

  /**
   * Ends {@code process} and every process it started, as {@link Process#destroy()} ends each: on
   * Windows a {@code .cmd} shim is started as that shim's process while the real program runs under
   * it, so ending only the process would leave the program running.
   */
  public static void kill(Process process) {
    Objects.requireNonNull(process, "process");
    process.descendants().forEach(ProcessHandle::destroy);
    process.destroy();
  }

  /** {@link #kill}, as {@link Process#destroyForcibly()} ends each process. */
  public static void killForcibly(Process process) {
    Objects.requireNonNull(process, "process");
    process.descendants().forEach(ProcessHandle::destroyForcibly);
    process.destroyForcibly();
  }

  private static List<String> candidates(Rules rules, String name, String pathext) {
    if (rules == Rules.POSIX) {
      return List.of(name);
    }
    var exts = extensions(pathext);
    var lower = name.toLowerCase(Locale.ROOT);
    for (var e : exts) {
      if (lower.endsWith(e.toLowerCase(Locale.ROOT))) {
        return List.of(name);
      }
    }
    var out = new ArrayList<String>();
    for (var e : exts) {
      var l = e.toLowerCase(Locale.ROOT);
      out.add(name + l);
      if (!l.equals(e)) {
        out.add(name + e);
      }
    }
    return out;
  }
}
