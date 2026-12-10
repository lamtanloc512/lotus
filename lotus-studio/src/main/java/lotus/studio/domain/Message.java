package lotus.studio.domain;

/**
 * Something that happened: the user pressed a key, a request answered. Each feature's messages are
 * a sealed interface of their own in the feature's package, so no package holds every message and
 * the compiler still checks each feature's {@code switch}. Value type.
 */
public interface Message {}
