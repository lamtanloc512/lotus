package lotus.api;

/**
 * Builds the UI tree for a state. Must be pure: the same state gives an equal tree, with no I/O, no
 * clock, no randomness and no mutation.
 *
 * @param <S> the state type
 * @param <M> the message type its handlers produce
 */
@FunctionalInterface
public interface View<S, M> {

    /** The tree for {@code state}, built with {@code ui}. */
    Node<M> render(S state, Ui<M> ui);
}
