package lotus.studio.domain.terminal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Platform;

/**
 * Which shell a terminal runs and what its program finds in its environment. Pure: the variables
 * are given, never read here.
 *
 * <p>Laws ({@code ShellsTest}): {@link #environment} keeps every variable the user's login shell
 * set except those of that one shell ({@link #OWN}) and gives the terminal's own over them; {@link
 * #variables} of {@code NAME=value} entries ended by NUL gives them back.
 */
public final class Shells {

  private Shells() {}

  /** What every terminal's program finds in its environment. */
  public static final Map<String, String> ENVIRONMENT =
      Map.of("TERM", "xterm-256color", "COLORTERM", "truecolor", "TERM_PROGRAM", "LotusStudio");

  /**
   * What a shell prints around its environment, so the noise an interactive shell prints is left.
   */
  public static final String MARK = "__LOTUS_STUDIO_ENV__";

  /** The variables of one shell process, which another process must not take from it. */
  public static final Set<String> OWN =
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

  /** The user's shell, as a login shell: {@code $SHELL}, else zsh on macOS and bash elsewhere. */
  public static List<String> shell(Map<String, String> env, Platform platform) {
    var shell =
        Optional.ofNullable(env.get("SHELL"))
            .filter(s -> !s.isBlank())
            .orElse(
                platform == Platform.MAC
                    ? "/bin/zsh"
                    : platform == Platform.WINDOWS ? "cmd.exe" : "/bin/bash");
    return platform == Platform.WINDOWS ? List.of(shell) : List.of(shell, "-l");
  }

  /** What runs {@code line} in the user's login shell on {@code platform}. */
  public static List<String> command(String line, Map<String, String> env, Platform platform) {
    if (platform == Platform.WINDOWS) {
      return List.of("cmd.exe", "/c", line);
    }
    return List.of(shell(env, platform).getFirst(), "-lc", line);
  }

  /**
   * The command that prints an interactive login shell's environment between two {@link #MARK}s.
   */
  public static List<String> printing(Map<String, String> env, Platform platform) {
    return List.of(
        shell(env, platform).getFirst(),
        "-i",
        "-l",
        "-c",
        "printf '%s' " + MARK + "; command env -0; printf '%s' " + MARK);
  }

  /** The text between the first two {@link #MARK}s of {@code output}, if there are two. */
  public static Optional<String> between(String output) {
    int a = output.indexOf(MARK);
    if (a < 0) {
      return Optional.empty();
    }
    int b = output.indexOf(MARK, a + MARK.length());
    return b < 0 ? Optional.empty() : Optional.of(output.substring(a + MARK.length(), b));
  }

  /**
   * The variables {@code env -0} printed: {@code NAME=value} entries ended by NUL; an entry with no
   * {@code =} or an empty name is left out, and a name given twice keeps its last value, without
   * those {@link #OWN} names.
   */
  public static Map<String, String> variables(String printed) {
    var out = new HashMap<String, String>();
    for (var entry : printed.split("\0")) {
      int eq = entry.indexOf('=');
      if (eq > 0) {
        out.put(entry.substring(0, eq), entry.substring(eq + 1));
      }
    }
    out.keySet().removeAll(OWN);
    return Map.copyOf(out);
  }

  /**
   * What a program finds in its environment over {@code inherited}: {@code login}, the variables
   * the user's interactive login shell set, under {@link #ENVIRONMENT}, and a UTF-8 locale when
   * none is set (an app opened from the Finder has no {@code LANG}, and programs would print
   * accents as {@code ?}). A task's shell is not interactive ({@code zsh -lc}) and does not read
   * {@code ~/.zshrc}; {@code login} gives it the {@code JAVA_HOME} and {@code PATH} set there.
   */
  public static Map<String, String> environment(
      Map<String, String> inherited, Map<String, String> login) {
    var out = new HashMap<>(login);
    out.putAll(ENVIRONMENT);
    boolean locale = false;
    for (var k : List.of("LC_ALL", "LC_CTYPE", "LANG")) {
      var v = login.containsKey(k) ? login.get(k) : inherited.get(k);
      locale |= v != null && !v.isBlank();
    }
    if (!locale) {
      out.put("LANG", "en_US.UTF-8");
    }
    return Map.copyOf(out);
  }
}
