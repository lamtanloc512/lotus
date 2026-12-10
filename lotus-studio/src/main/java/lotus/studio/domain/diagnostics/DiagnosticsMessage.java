package lotus.studio.domain.diagnostics;

import java.util.Objects;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** The palette's way to what Studio knows of itself: Copy Diagnostics. Value types. */
public sealed interface DiagnosticsMessage extends Message {

  /** Put the diagnostics on the clipboard. */
  record CopyAll() implements DiagnosticsMessage {}

  /** The diagnostics were put on the clipboard, or could not be. */
  record Copied(Result<Boolean> outcome) implements DiagnosticsMessage {
    public Copied {
      Objects.requireNonNull(outcome, "outcome");
    }
  }
}
