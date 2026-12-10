package lotus.studio.application.git;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Rope;
import lotus.studio.application.Request;
import lotus.studio.domain.git.Blamed;

/**
 * Read the commit of each line of {@code text}, the buffer of {@code path} in the repository at
 * {@code top}, unsaved edits included. Answers git's blame and when it gave it. Value type.
 */
public record ReadBlame(Path top, String path, Rope text) implements Request<Blamed.Read> {
  public ReadBlame {
    Objects.requireNonNull(top, "top");
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(text, "text");
  }
}
