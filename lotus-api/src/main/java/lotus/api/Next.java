package lotus.api;

import java.util.Objects;

/**
 * What {@code update} returns: the next state and the work to start.
 *
 * <p>Value type: immutable and thread-safe if its state is.
 *
 * @param state the next state
 * @param cmd   the work for the runtime to run
 * @param <S>   the state type
 * @param <M>   the message type
 */
public record Next<S, M>(S state, Cmd<M> cmd) {

    public Next {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(cmd, "cmd");
    }

    /** The next state, with no work. */
    public static <S, M> Next<S, M> of(S state) {
        return new Next<>(state, Cmd.none());
    }

    /** The next state and the work to start. */
    public static <S, M> Next<S, M> of(S state, Cmd<M> cmd) {
        return new Next<>(state, cmd);
    }
}
