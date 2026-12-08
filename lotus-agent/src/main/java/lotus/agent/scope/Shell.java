package lotus.agent.scope;

import java.util.List;
import java.util.Locale;

/**
 * The command line an agent's command runs under ({@code execute}, {@code start_background}):
 * {@code cmd /c} on Windows; elsewhere bash, the user's login profile read first as a login shell
 * reads it ({@code /etc/profile}, then the first of {@code ~/.bash_profile}, {@code ~/.bash_login}
 * and {@code ~/.profile}), so what it exports ({@code PATH}, a version manager's homes) holds for
 * the command. The profile runs silently, with no input: what it prints, such as a tool's complaint
 * under macOS's older bash, is not taken for the command's output. The system's folders ({@code
 * /usr/local/bin}, {@code /usr/bin}, {@code /bin}, {@code /usr/sbin}, {@code /sbin}) end the {@code
 * PATH} when the profile left them out, so a profile that sets it wrongly cannot take away {@code
 * sed} or {@code git}. The command sees no positional parameters, and its exit status is the
 * line's.
 */
final class Shell {

  private static final String LOGIN =
      "{ if [ -r /etc/profile ]; then . /etc/profile; fi;"
          + " for f in \"$HOME/.bash_profile\" \"$HOME/.bash_login\" \"$HOME/.profile\"; do"
          + " if [ -r \"$f\" ]; then . \"$f\"; break; fi; done; } </dev/null >/dev/null 2>&1;"
          + " for d in /usr/local/bin /usr/bin /bin /usr/sbin /sbin; do"
          + " case \":$PATH:\" in *\":$d:\"*) ;; *) PATH=\"$PATH:$d\";; esac; done; export PATH;"
          + " __lotus_command=$1; set --; eval \"$__lotus_command\"";

  private Shell() {}

  /** The program and arguments that run {@code command}. */
  static List<String> of(String command) {
    boolean windows =
        System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    return windows
        ? List.of("cmd", "/c", command)
        : List.of("/bin/bash", "-c", LOGIN, "bash", command);
  }
}
