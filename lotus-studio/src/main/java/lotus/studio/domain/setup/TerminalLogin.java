package lotus.studio.domain.setup;

import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Interaction;

/**
 * Claude Code's own {@code claude mcp login <server>}, run in a terminal tab when the sign-in
 * through the browser did not end signed in (ADR 0104, ADR 0113). It reads only Claude Code's own
 * settings, so it is offered for a server they name, and only for a name no shell acts on once
 * quoted.
 *
 * <p>Pure functions (FP); the program's path and whether the settings name the server are read by
 * the shell and passed in.
 */
public final class TerminalLogin {

  /** The characters, besides ASCII letters and digits, a name put on a command line may hold. */
  public static final String PLAIN = "-_.:@/ ";

  private TerminalLogin() {}

  /**
   * Whether {@code server} may go on a command line: not empty, not read as an option (a leading
   * {@code -}), and only ASCII letters, digits and {@value #PLAIN}, none of which a POSIX shell or
   * cmd acts on once quoted. A cloned project's {@code .mcp.json} can name a server anything.
   */
  public static boolean plainName(String server) {
    if (server.isEmpty() || server.charAt(0) == '-') {
      return false;
    }
    for (int i = 0; i < server.length(); i++) {
      char c = server.charAt(i);
      boolean ascii = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9';
      if (!ascii && PLAIN.indexOf(c) < 0) {
        return false;
      }
    }
    return true;
  }

  /**
   * The shell line that signs in to {@code server} on {@code platform}: {@code program} ({@code
   * claude} from the search path when none was found), {@code mcp}, {@code login} and the server,
   * each a word of the platform's shell; on Windows in one more pair of quotes, which {@code cmd
   * /c} takes off whole. Fails, naming why, when the server's name is not {@link #plainName}, when
   * Claude Code's own settings do not name it ({@code listed}), or on Windows when the program's
   * path holds what cmd acts on even inside quotes.
   *
   * <p>Laws ({@code TerminalLoginLawsTest}): a line is made exactly when the name is plain, listed
   * and, on Windows, the path is safe for cmd; on POSIX its words read back are the program, {@code
   * mcp}, {@code login} and the server.
   */
  public static Result<String> line(
      Optional<String> program, String server, boolean listed, Platform platform) {
    if (!plainName(server)) {
      return Result.err(
          "Studio does not put this server's name on a command line: it holds characters a shell"
              + " acts on.");
    }
    if (!listed) {
      return Result.err(
          "claude mcp login reads only Claude Code's own settings, and this server is set up in"
              + " Studio alone. Sign in through the browser instead.");
    }
    var claude = program.orElse("claude");
    if (platform == Platform.WINDOWS && !cmdSafe(claude)) {
      return Result.err(
          "Studio does not put the claude program's path on a command line: it holds characters"
              + " cmd acts on.");
    }
    var words = Interaction.shellWords(List.of(claude, "mcp", "login", server), platform);
    return Result.ok(platform == Platform.WINDOWS ? "\"" + words + "\"" : words);
  }

  /** Whether cmd leaves {@code word} as it is inside quotes. */
  static boolean cmdSafe(String word) {
    return word.chars().noneMatch(c -> c == '%' || c == '"' || c == '!' || c < 0x20 || c == 0x7f);
  }
}
