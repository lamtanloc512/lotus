package lotus.studio.application.editor;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.editor.Contents;

/**
 * Read {@code file}: its text, a picture, or what it is when it is neither. Value type.
 *
 * @param file the file
 * @param charset the character set to read its text in; empty to tell it from the bytes
 */
public record ReadFile(Path file, Optional<String> charset) implements Request<Contents> {
  public ReadFile {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(charset, "charset");
  }

  /** Read {@code file}, its character set told from its bytes. */
  public ReadFile(Path file) {
    this(file, Optional.empty());
  }
}
