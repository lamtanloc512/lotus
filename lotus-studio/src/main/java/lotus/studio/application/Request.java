package lotus.studio.application;

/**
 * A request for I/O, as a value: what to do outside, and what it answers ({@code T}). A handler
 * asks for one with {@link Requests#ask}; a {@link Performer} does it. Value type.
 *
 * @param <T> what it answers
 */
public interface Request<T> {}
