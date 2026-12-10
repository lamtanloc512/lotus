package lotus.studio.domain.git;

import java.nio.file.Path;
import java.util.Objects;

/**
 * The caret on line {@code line} (from 0) of {@code file}, and whether it rested there for the
 * blame's delay ({@code git.inline_blame.delay_ms}). Value type.
 */
public record Pause(Path file, int line, boolean rested) {

  public Pause {
    Objects.requireNonNull(file, "file");
  }

  /** Whether this pause is on {@code line} of {@code file}. */
  public boolean at(Path f, int l) {
    return file.equals(f) && line == l;
  }
}
