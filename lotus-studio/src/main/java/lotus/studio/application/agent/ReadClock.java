package lotus.studio.application.agent;

import lotus.studio.application.Request;

/**
 * Read the clock: the time now, in milliseconds since 1970, which the Agent view's sidebar counts
 * its sessions' ages from. Value type.
 */
public record ReadClock() implements Request<Long> {}
