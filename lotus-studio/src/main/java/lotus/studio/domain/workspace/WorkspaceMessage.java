package lotus.studio.domain.workspace;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.Viewport;
import lotus.studio.domain.Message;

/** What happens as the window is left and found again. Value types. */
public sealed interface WorkspaceMessage extends Message {

  /**
   * Quit (⌘Q, or the window's close button): keep the unsaved files and the window, then close; or
   * ask first when unsaved files would be lost.
   */
  record Quit() implements WorkspaceMessage {}

  /** The window and the unsaved files were written for the next launch, or why not. */
  record Left(Result<Boolean> written) implements WorkspaceMessage {}

  /** The window was told to close. */
  record Closed(Result<Boolean> done) implements WorkspaceMessage {}

  /** Read what was kept for {@code root} (empty: no folder) and open it again. */
  record Load(Optional<Path> root) implements WorkspaceMessage {
    public Load {
      Objects.requireNonNull(root, "root");
    }
  }

  /** What was kept for {@code root}, read. */
  record Loaded(Optional<Path> root, Result<Found> found) implements WorkspaceMessage {}

  /** The unsaved files kept for a folder were forgotten once open again. */
  record Forgotten(Result<Boolean> done) implements WorkspaceMessage {}

  /** The window of a folder left for another was kept. */
  record Stored(Result<Boolean> done) implements WorkspaceMessage {}

  /** {@code file}'s editor now shows {@code view}. */
  record Viewed(Path file, Viewport view) implements WorkspaceMessage {
    public Viewed {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(view, "view");
    }
  }

  /**
   * Typing rested in {@code file} while it held {@code text}: autosave it, and remember the unsaved
   * files in case the app ends without quitting.
   */
  record Rested(Path file, Rope text) implements WorkspaceMessage {
    public Rested {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(text, "text");
    }
  }

  /** The unsaved files were remembered. */
  record Remembered(Result<Boolean> done) implements WorkspaceMessage {}
}
