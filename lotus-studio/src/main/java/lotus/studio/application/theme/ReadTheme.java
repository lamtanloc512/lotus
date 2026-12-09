package lotus.studio.application.theme;

import java.nio.file.Path;
import java.util.Objects;
import lotus.kit.Look;
import lotus.studio.application.Request;

/** Read the VS Code theme in {@code file}. Value type. */
public record ReadTheme(Path file) implements Request<Look> {
  public ReadTheme {
    Objects.requireNonNull(file, "file");
  }
}
