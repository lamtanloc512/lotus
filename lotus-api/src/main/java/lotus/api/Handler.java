package lotus.api;

import java.util.Objects;

/**
 * An input handler attached to a node. A handler never runs code: it names the message to send.
 *
 * @param <M> the message type
 */
public sealed interface Handler<M> {

    /**
     * Sends {@code message} when the node is pressed (click, tap, Enter or Space while focused).
     *
     * @param message the message to send
     * @param <M>     the message type
     */
    record OnPress<M>(M message) implements Handler<M> {
        public OnPress {
            Objects.requireNonNull(message, "message");
        }
    }
}
