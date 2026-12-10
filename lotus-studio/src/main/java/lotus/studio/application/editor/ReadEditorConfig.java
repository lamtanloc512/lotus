package lotus.studio.application.editor;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import lotus.studio.application.Request;

/**
 * Read the {@code .editorconfig} properties that apply to {@code file}: from the files in its
 * folder and each one above, up to the first that is a root. Answers none when there are none.
 * Value type.
 */
public record ReadEditorConfig(Path file) implements Request<Map<String, String>> {
  public ReadEditorConfig {
    Objects.requireNonNull(file, "file");
  }
}
