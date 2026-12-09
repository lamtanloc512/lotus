package lotus.studio.application.editor;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Rope;
import lotus.studio.application.Request;

/**
 * Write {@code text} to {@code file} in UTF-8, each {@code \n} as {@code eol}; answers the text
 * written. Value type.
 */
public record WriteFile(Path file, Rope text, String eol) implements Request<Rope> {
  public WriteFile {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(eol, "eol");
  }
}
