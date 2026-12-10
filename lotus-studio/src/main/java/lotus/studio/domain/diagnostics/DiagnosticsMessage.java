package lotus.studio.domain.diagnostics;

import lotus.api.Result;
import lotus.studio.domain.Message;

/** What happens to Lotus Studio's own log. Value types. */
public sealed interface DiagnosticsMessage extends Message {

  /** Open the log file (Open Log). */
  record OpenLog() implements DiagnosticsMessage {}

  /** The log was opened, or why not. */
  record Opened(Result<Boolean> opened) implements DiagnosticsMessage {}
}
