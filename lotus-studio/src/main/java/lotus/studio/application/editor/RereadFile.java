package lotus.studio.application.editor;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.application.Request;
import lotus.studio.domain.editor.Contents;

/**
 * Read {@code file} again after a change on disk: what it holds, or empty when it is gone. Value
 * type.
 *
 * @param file the file
 * @param charset the character set to read its text in; empty to tell it from the bytes
 */
public record RereadFile(Path file, Optional<String> charset)
    implements Request<Optional<Contents>> {
  public RereadFile {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(charset, "charset");
  }
}
