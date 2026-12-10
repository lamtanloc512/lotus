package lotus.studio.application;

/**
 * Does one kind of {@link Request}, off the UI thread: the only place I/O happens. Implemented in
 * {@code lotus.studio.infrastructure}; made once at start by {@code boot}.
 *
 * <p>Law: every kind of request a handler asks has exactly one performer, or {@link Dispatcher}
 * fails when it is made.
 *
 * @param <R> the request it does
 */
public interface Performer<R extends Request<?>> {

  /** The request it does: one record, or a sealed family of them, which it then does all of. */
  Class<R> performs();

  /** Does {@code request}; what it returns is what the request's type says it answers. */
  Object perform(R request) throws Exception;
}
