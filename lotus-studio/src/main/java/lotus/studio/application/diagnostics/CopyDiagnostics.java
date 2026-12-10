package lotus.studio.application.diagnostics;

import lotus.studio.application.Request;

/**
 * Put the diagnostics on the clipboard: the runtime, where the UI thread's time went, the newest
 * log lines. Value type.
 */
public record CopyDiagnostics() implements Request<Boolean> {}
