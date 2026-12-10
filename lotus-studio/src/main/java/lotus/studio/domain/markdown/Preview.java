package lotus.studio.domain.markdown;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * The Markdown preview beside the editor: which file it draws, while open. It draws the file's text
 * as the editor holds it, so it follows every edit; when the file's tab closes it says so. Value
 * type.
 *
 * @param source the Markdown file drawn, or empty while the preview is closed
 */
public record Preview(Optional<Path> source) {

  /** Closed. */
  public static final Preview NONE = new Preview(Optional.empty());

  public Preview {
    Objects.requireNonNull(source, "source");
  }

  /** Whether it is open. */
  public boolean open() {
    return source.isPresent();
  }
}
