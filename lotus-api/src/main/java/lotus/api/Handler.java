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

    /**
     * Sends {@code message} when {@code keystroke} is pressed while focus is on this node or inside it.
     * A key goes first to the focused node, then up through its ancestors; the deepest binding wins. With
     * nothing focused, only the root's bindings listen. A focused text input keeps typing keys (printable
     * keys without Control or Command) and its editing keys for itself.
     *
     * <p>The keystroke stays as written, so {@code mod} is read by the host that runs the program (Command
     * on macOS, Control elsewhere), not by the machine that built the view.
     *
     * @param keystroke the keystroke as written, such as {@code mod-s}; checked when the handler is made
     * @param message   the message to send
     * @param <M>       the message type
     */
    record OnKey<M>(String keystroke, M message) implements Handler<M> {

        /**
         * @throws IllegalArgumentException if {@code keystroke} cannot be read
         */
        public OnKey {
            Objects.requireNonNull(keystroke, "keystroke");
            Objects.requireNonNull(message, "message");
            Keystroke.parse(keystroke, Platform.MAC); // fail now, not at the first key press
        }

        /** {@code true} if {@code pressed} is this binding on {@code platform}. */
        public boolean matches(Keystroke pressed, Platform platform) {
            return Keystroke.parse(keystroke, platform).equals(pressed);
        }
    }

    /**
     * Dragging this box moves the window, and a double click zooms it as the user's settings say: for an app
     * that draws its own title bar (tabs and buttons where the system's title bar was). Pressable and focusable
     * nodes inside it keep their clicks; only its empty parts drag. Hosts without windows ignore it.
     *
     * @param <M> the message type
     */
    record DragWindow<M>() implements Handler<M> {
    }
}
