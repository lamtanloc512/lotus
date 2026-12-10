package lotus.studio.application.terminal;

import lotus.studio.application.Request;

/**
 * Hang up tab {@code id}'s program and what it started; its run then answers how it ended. Answers
 * {@code true}. Value type.
 */
public record StopTerminal(int id) implements Request<Boolean> {}
