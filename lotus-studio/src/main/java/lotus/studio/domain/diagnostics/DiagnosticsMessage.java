package lotus.studio.domain.diagnostics;

import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/**
 * The palette's way to what Studio knows of itself: Open Log shows its log file, Copy Diagnostics
 * puts the diagnostics on the clipboard. Value types.
 */
public sealed interface DiagnosticsMessage extends Message {

  /** Open the log file (Open Log). */
  record OpenLog() implements DiagnosticsMessage {}

  /** The log was opened, or why not. */
  record Opened(Result<Boolean> opened) implements DiagnosticsMessage {
    public Opened {
      Objects.requireNonNull(opened, "opened");
    }
  }

  /** Put the diagnostics on the clipboard. */
  record CopyAll() implements DiagnosticsMessage {}

  /** The diagnostics gathered to copy, or why they could not be. */
  record Gathered(Result<String> text) implements DiagnosticsMessage {
    public Gathered {
      java.util.Objects.requireNonNull(text, "text");
    }
  }

  /** The diagnostics were put on the clipboard, or could not be. */
  record Copied(Result<Boolean> outcome) implements DiagnosticsMessage {
    public Copied {
      Objects.requireNonNull(outcome, "outcome");
    }
  }
}
