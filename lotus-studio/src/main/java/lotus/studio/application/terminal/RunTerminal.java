package lotus.studio.application.terminal;

import java.nio.file.Path;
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
 */
public record RunTerminal(
    int id, Optional<Path> folder, Optional<String> line, int columns, int rows, int scrollback)
    implements Request<Exit> {
  public RunTerminal {
    Objects.requireNonNull(folder, "folder");
    Objects.requireNonNull(line, "line");
  }
}
