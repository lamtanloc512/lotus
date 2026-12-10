package lotus.studio.application.terminal;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.process.Exit;
import lotus.studio.application.Request;

/**
 * Run tab {@code id}'s program on a pseudo-terminal of {@code columns} by {@code rows} until it
 * ends: the user's login shell when {@code line} is empty, else {@code line} run by it with the
 * login shell's environment. Its start and its screens come back as messages while it runs; it
 * answers how it ended. Value type.
 *
 * @param id the tab
 * @param folder where it starts; empty for the home folder
 * @param line the command line, or empty for an interactive shell
 * @param columns cells across
 * @param rows cells down
 * @param scrollback the rows its screen keeps after they scroll off
 * @param setup the shell, the variables and the virtual environment the settings ask for
 */
public record RunTerminal(
    int id,
    Optional<Path> folder,
    Optional<String> line,
    int columns,
    int rows,
    int scrollback,
    Setup setup)
    implements Request<Exit> {
  public RunTerminal {
    Objects.requireNonNull(folder, "folder");
    Objects.requireNonNull(line, "line");
    Objects.requireNonNull(setup, "setup");
  }

  /** As the settings say by default. */
  public RunTerminal(
      int id, Optional<Path> folder, Optional<String> line, int columns, int rows, int scrollback) {
    this(id, folder, line, columns, rows, scrollback, Setup.DEFAULT);
  }

  /**
   * What the settings ask of a new terminal. Value type.
   *
   * @param shell {@code terminal.shell}: the program a shell tab runs, with its arguments; empty
   *     for the login shell
   * @param variables {@code terminal.env}: added over its environment
   * @param venv {@code terminal.detect_venv}: a new shell activates the folder's Python virtual
   *     environment
   */
  public record Setup(String shell, Map<String, String> variables, boolean venv) {

    /** The login shell, nothing added, no virtual environment. */
    public static final Setup DEFAULT = new Setup("", Map.of(), false);

    public Setup {
      Objects.requireNonNull(shell, "shell");
      variables = Map.copyOf(variables);
    }
  }
}
