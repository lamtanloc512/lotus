package lotus.studio.application.workspace;

import lotus.studio.application.Request;

/** Close the window, which ends the app. Answers {@code true}. Value type. */
public record CloseWindow() implements Request<Boolean> {}
