package lotus.studio.application.editor;

import java.nio.file.Path;
import java.util.Objects;
import lotus.studio.application.Request;
import lotus.studio.domain.editor.Contents;

/** Read {@code file}: its text, or what it is when it is not text. Value type. */
public record ReadFile(Path file) implements Request<Contents> {
  public ReadFile {
    Objects.requireNonNull(file, "file");
  }
}
