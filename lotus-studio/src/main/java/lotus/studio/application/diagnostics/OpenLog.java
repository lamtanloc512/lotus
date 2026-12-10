package lotus.studio.application.diagnostics;

import lotus.studio.application.Request;

/**
 * Open Lotus Studio's log file in the system's own app for it; fails when there is none yet.
 * Answers {@code true}. Value type.
 */
public record OpenLog() implements Request<Boolean> {}
