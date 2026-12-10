package lotus.studio.application.terminal;

import lotus.studio.application.Request;

/**
 * Sound the system's alert, as a terminal's bell does with {@code terminal.bell} on. Value type.
 */
public record Beep() implements Request<Boolean> {}
