package lotus.api;

/**
 * A handler that is itself the state change: the message type of small programs built with
 * {@link Program#simple}. Must be pure.
 *
 * <pre>{@code ui.button("+", s -> new Model(s.count() + 1))}</pre>
 *
 * @param <S> the state type
 */
@FunctionalInterface
public interface Update<S> {

    /** The state after this change. */
    S apply(S state);
}
