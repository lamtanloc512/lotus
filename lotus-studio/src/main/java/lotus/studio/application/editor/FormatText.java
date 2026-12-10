package lotus.studio.application.editor;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Indent;
import lotus.api.Rope;
import lotus.studio.application.Request;

/**
 * Format {@code text}, the text of {@code file}, indented by {@code indent}, as the file's language
 * formats it; answers the formatted text, or empty when nothing formats that file. The save
 * pipeline asks it when Format on save is on, between reading the {@code .editorconfig} and the
 * fixes. Value type.
 */
public record FormatText(Path file, Rope text, Indent indent) implements Request<Optional<Rope>> {
  public FormatText {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(indent, "indent");
  }
}
