package lotus.studio.application.terminal;

import lotus.studio.application.Request;

/**
 * Clear tab {@code id}'s screen and scrollback where its program's output is parsed, so what comes
 * next is drawn on a clean screen. Answers {@code true}. Value type.
 */
public record ClearTerminal(int id) implements Request<Boolean> {}
