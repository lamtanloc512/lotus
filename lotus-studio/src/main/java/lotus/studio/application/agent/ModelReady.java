package lotus.studio.application.agent;

import lotus.studio.application.Request;

/**
 * Whether a request can run now: the settings name a model, the engine runs its provider and the
 * key is here. Asked again after the settings change, so the composer never keeps a stale answer
 * from the start of the window. Answers {@code true} or {@code false}.
 */
public record ModelReady() implements Request<Boolean> {}
