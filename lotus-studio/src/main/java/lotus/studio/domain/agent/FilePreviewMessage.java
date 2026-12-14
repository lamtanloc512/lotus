package lotus.studio.domain.agent;

import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/**
 * What the user does to the files open beside the chat in the Agent view's right-hand panel (ADR
 * 0140), for the session shown, and what a read of one gives back. Value types.
 */
public sealed interface FilePreviewMessage extends Message {

  /**
   * {@code path}, as the agent or a card wrote it, opened beside the chat in {@code mode} when the
   * Agent view is shown; in the editor when it is not.
   */
  record Open(String path, FilePreview.Mode mode) implements FilePreviewMessage {
    public Open {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(mode, "mode");
    }
  }

  /** What reading {@code path}, open in session {@code session}, gave. */
  record Read(String session, String path, Result<FilePreview.Body> read)
      implements FilePreviewMessage {
    public Read {
      Objects.requireNonNull(session, "session");
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(read, "read");
    }
  }

  /** The open file {@code path} shown. */
  record Show(String path) implements FilePreviewMessage {
    public Show {
      Objects.requireNonNull(path, "path");
    }
  }

  /** The open file {@code path} closed. */
  record Close(String path) implements FilePreviewMessage {
    public Close {
      Objects.requireNonNull(path, "path");
    }
  }

  /** The shown file closed: Close File Preview, and Close Tab while a file is shown. */
  record CloseShown() implements FilePreviewMessage {}

  /** The open file {@code path} shown as {@code mode}. */
  record Mode(String path, FilePreview.Mode mode) implements FilePreviewMessage {
    public Mode {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(mode, "mode");
    }
  }

  /** The open file {@code path} opened in the editor, the Editor view shown. */
  record Edit(String path) implements FilePreviewMessage {
    public Edit {
      Objects.requireNonNull(path, "path");
    }
  }
}
