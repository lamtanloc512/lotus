package lotus.studio.domain.terminal;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
 * #variables} of {@code NAME=value} entries ended by NUL gives them back; {@link #words} of words
 * joined by blanks, each without blanks or quotes, gives them back; a variable the user added
 * ({@link #assigned}) wins over every other.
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

  /**
   * The shell new terminals run: {@code setting} split into words ({@link #words}), or the user's
   * login shell ({@link #shell(Map, Platform)}) when it is empty or {@code system}.
   */
  public static List<String> shell(String setting, Map<String, String> env, Platform platform) {
    var words = words(setting);
    return words.isEmpty() || words.equals(List.of("system")) ? shell(env, platform) : words;
  }

  /** {@code line} split at blanks, a part in single or double quotes kept whole without them. */
  public static List<String> words(String line) {
    var out = new ArrayList<String>();
    var word = new StringBuilder();
    boolean any = false;
    char quote = 0;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (quote != 0) {
        if (c == quote) {
          quote = 0;
        } else {
          word.append(c);
        }
      } else if (c == '"' || c == '\'') {
        quote = c;
        any = true;
      } else if (Character.isWhitespace(c)) {
        if (any) {
          out.add(word.toString());
          word.setLength(0);
          any = false;
        }
      } else {
        word.append(c);
        any = true;
      }
    }
    if (any) {
      out.add(word.toString());
    }
    return List.copyOf(out);
  }

  /**
   * The variables of a {@code NAME=value, ...} list ({@code terminal.env}); an item with no name or
   * no {@code =} is left out.
   */
  public static Map<String, String> assigned(String list) {
    var out = new LinkedHashMap<String, String>();
    for (var item : list.split(",")) {
      int eq = item.indexOf('=');
      var name = eq < 0 ? "" : item.substring(0, eq).strip();
      if (!name.isEmpty()) {
        out.put(name, item.substring(eq + 1).strip());
      }
    }
    return out;
  }

  /**
   * {@link #environment(Map, Map)} with {@code extra}, the variables the user adds and the
   * project's JDK, over all; a {@code JAVA_HOME} in {@code extra} also puts its {@code bin} first
   * on the {@code PATH} (ADR 0132), so {@code java} is the JDK {@code JAVA_HOME} names.
   */
  public static Map<String, String> environment(
      Map<String, String> inherited, Map<String, String> login, Map<String, String> extra) {
    var out = new HashMap<>(environment(inherited, login));
    out.putAll(extra);
    var java = extra.get("JAVA_HOME");
    if (java != null && !java.isBlank()) {
      var key =
          out.keySet().stream()
              .filter(k -> k.equalsIgnoreCase("PATH"))
              .findFirst()
              .or(() ->
                  inherited.keySet().stream().filter(k -> k.equalsIgnoreCase("PATH")).findFirst());
      var bin = Path.of(java.strip()).resolve("bin").toString();
      var path = key.map(k -> out.getOrDefault(k, inherited.getOrDefault(k, ""))).orElse("");
      out.put(key.orElse("PATH"), path.isEmpty() ? bin : bin + File.pathSeparator + path);
    }
    return Map.copyOf(out);
  }

  /** The virtual environments a shell activates, by folder name, in the order looked for. */
  public static final List<String> VENVS = List.of(".venv", "venv", ".env", "env");

  /**
   * The line that activates the virtual environment {@code venv} in {@code shell}'s language:
   * {@code activate.fish} for fish, {@code activate.csh} for csh and tcsh, {@code activate.nu} for
   * Nushell, else {@code activate}; ended by a carriage return.
   */
  public static String activation(Path venv, List<String> shell) {
    var name = name(shell);
    var quoted = "'" + script(venv, shell).toString().replace("'", "'\\''") + "'";
    return (name.equals("nu")
            ? "overlay use "
            : name.equals("sh") || name.equals("dash") ? ". " : "source ")
        + quoted
        + "\r";
  }

  /** The activation script of {@code venv} that {@code shell} reads. */
  public static Path script(Path venv, List<String> shell) {
    return venv.resolve("bin")
        .resolve(
            switch (name(shell)) {
              case "fish" -> "activate.fish";
              case "csh", "tcsh" -> "activate.csh";
              case "nu" -> "activate.nu";
              default -> "activate";
            });
  }

  private static String name(List<String> command) {
    var first = command.isEmpty() ? "terminal" : command.getFirst();
    var name = Path.of(first).getFileName();
    return name == null ? first : name.toString();
  }
}
