package lotus.studio.application.editor;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Rope;
import lotus.studio.application.Request;

/**
 * Write {@code text} to {@code file} in {@code charset}, each {@code \n} as {@code eol}; answers
 * the text written, or fails without touching the file when a character has no place in the
 * charset. Value type.
 */
public record WriteFile(Path file, Rope text, String eol, String charset) implements Request<Rope> {
  public WriteFile {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(eol, "eol");
    Objects.requireNonNull(charset, "charset");
  }
}
