package lotus.studio.application.files;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;

/** Open the system's terminal in {@code folder}. Value type. */
public record OpenTerminal(Path folder) implements Request<Boolean> {
  public OpenTerminal {
    Objects.requireNonNull(folder, "folder");
  }
}
