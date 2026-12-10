package lotus.studio.domain.markdown;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens to the Markdown preview. Value types. */
public sealed interface PreviewMessage extends Message {

  /** Preview the shown Markdown file beside the editor. */
  record Open() implements PreviewMessage {}

  /** Close the preview. */
  record Close() implements PreviewMessage {}

  /**
   * A link pressed in the preview of a file in {@code folder}: {@code target} as the Markdown
   * writes it.
   */
  record Follow(Path folder, String target) implements PreviewMessage {
    public Follow {
      Objects.requireNonNull(folder, "folder");
      Objects.requireNonNull(target, "target");
    }
  }

  /** The browser, asked to open {@code address}. */
  record Browsed(String address, Result<Boolean> opened) implements PreviewMessage {}
}
