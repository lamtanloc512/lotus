package lotus.studio.application.terminal;

import lotus.studio.application.Request;

/**
 * Give tab {@code id}'s screen and pseudo-terminal {@code columns} by {@code rows} together;
 * nothing when it does not run. Answers {@code true}. Value type.
 */
public record ResizeTerminal(int id, int columns, int rows) implements Request<Boolean> {}
