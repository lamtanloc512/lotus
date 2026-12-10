package lotus.studio.application.lsp;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * The project's language server settings file {@code file}, written from {@link #TEMPLATE} when it
 * is not there; answers the file. Value type.
 */
public record MakeServerSettings(Path file) implements Request<Path> {

  /** What a new settings file holds: no server set up yet. */
  public static final String TEMPLATE =
      """
      {
        "languageServers": {
        }
      }
      """;

  public MakeServerSettings {
    Objects.requireNonNull(file, "file");
  }
}
