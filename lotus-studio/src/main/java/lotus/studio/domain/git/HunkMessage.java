package lotus.studio.domain.git;

import java.nio.file.Path;
import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/**
 * What happens to the changes shown inline in the editor, each known by its file and its first base
 * line. Value types.
 */
public sealed interface HunkMessage extends Message {

  /** Open the change of {@code file} known by base line {@code base}, or close it. */
  record Toggle(Path file, int base) implements HunkMessage {
    public Toggle {
      Objects.requireNonNull(file, "file");
    }
  }

  /** Open or close the change at the caret. */
  record ToggleAtCaret() implements HunkMessage {}

  /** Open every change of the file shown. */
  record ExpandAll() implements HunkMessage {}

  /** Close every change of the file shown. */
  record CollapseAll() implements HunkMessage {}

  /** Ask before putting the base lines of the change back in the text. */
  record Restore(Path file, int base) implements HunkMessage {
    public Restore {
      Objects.requireNonNull(file, "file");
    }
  }

  /** {@link Restore} for the change at the caret. */
  record RestoreAtCaret() implements HunkMessage {}

  /** Put the base lines of the change back in the text: the answer to {@link Restore}. */
  record Restored(Path file, int base) implements HunkMessage {
    public Restored {
      Objects.requireNonNull(file, "file");
    }
  }

  /** Stage the change alone. */
  record Stage(Path file, int base) implements HunkMessage {
    public Stage {
      Objects.requireNonNull(file, "file");
    }
  }

  /** {@link Stage} for the change at the caret. */
  record StageAtCaret() implements HunkMessage {}

  /** Staging {@code lines} of {@code file} ended. */
  record Staged(Path file, String lines, Result<Boolean> result) implements HunkMessage {
    public Staged {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(lines, "lines");
    }
  }

  /**
   * Go to the change after the one known by {@code base} ({@code next}), or before it, and open it.
   */
  record Step(Path file, int base, boolean next) implements HunkMessage {
    public Step {
      Objects.requireNonNull(file, "file");
    }
  }
}
