package lotus.studio.domain.quickopen;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens in Go to File. Value types. */
public sealed interface QuickOpenMessage extends Message {

  /** Open the field (⌘P); the folder is walked again meanwhile. */
  record Show() implements QuickOpenMessage {}

  /** The field changed. */
  record Typed(String text) implements QuickOpenMessage {
    public Typed {
      Objects.requireNonNull(text, "text");
    }
  }

  /** Move the chosen row by {@code delta}, wrapping round. */
  record Move(int delta) implements QuickOpenMessage {}

  /** Open {@code file}, the row clicked. */
  record Pick(Path file) implements QuickOpenMessage {
    public Pick {
      Objects.requireNonNull(file, "file");
    }
  }

  /** Open the chosen row (Enter). */
  record Confirm() implements QuickOpenMessage {}

  /** Close the field and open nothing (Escape, a click outside). */
  record Close() implements QuickOpenMessage {}

  /** Walk the open folder again: it was opened, or changed on disk. */
  record Refresh() implements QuickOpenMessage {}

  /** {@code root} walked: its files, up to {@code limit}, or why not. */
  record Indexed(Path root, int limit, Result<List<Path>> files) implements QuickOpenMessage {
    public Indexed {
      Objects.requireNonNull(root, "root");
      Objects.requireNonNull(files, "files");
    }
  }
}
