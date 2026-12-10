package lotus.studio.application.lsp;

import lotus.studio.application.Request;

/**
 * Fetch built-in servers when a file needs one, or not, in the user's {@code servers.json}. Value
 * type.
 */
public record SetAutoInstall(boolean on) implements Request<Boolean> {}
