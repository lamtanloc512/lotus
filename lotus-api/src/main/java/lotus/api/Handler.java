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
     * @param keystroke the keystroke as written, such as {@code mod-s}, or several separated by spaces, such as
     *                  {@code mod-k mod-s}; checked when the handler is made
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
            strokes(keystroke, Platform.MAC); // fail now, not at the first key press
        }

        /** {@code true} if {@code pressed} is this binding on {@code platform}: a binding of one stroke only. */
        public boolean matches(Keystroke pressed, Platform platform) {
            var strokes = strokes(platform);
            return strokes.size() == 1 && strokes.getFirst().equals(pressed);
        }

        /**
         * The keystrokes of this binding on {@code platform}: one for {@code mod-s}, several for a sequence such as
         * {@code mod-k mod-s}, typed one after another.
         */
        public java.util.List<Keystroke> strokes(Platform platform) {
            return strokes(keystroke, platform);
        }

        private static final java.util.Map<String, java.util.List<Keystroke>> READ =
                new java.util.concurrent.ConcurrentHashMap<>();

        /** The strokes {@code keystroke} spells on {@code platform}, read once: a key press looks at every binding. */
        private static java.util.List<Keystroke> strokes(String keystroke, Platform platform) {
            var key = platform.ordinal() + keystroke;
            var known = READ.get(key);
            if (known != null) {
                return known;
            }
            var words = keystroke.strip().split("\\s+");
            var out = new java.util.ArrayList<Keystroke>(words.length);
            for (var word : words) {
                out.add(Keystroke.parse(word, platform));
            }
            var read = java.util.List.copyOf(out);
            if (READ.size() >= 4096) {
                READ.clear(); // bounded: a program binds a few hundred distinct keys
            }
            READ.put(key, read);
            return read;
        }
    }

    /**
     * Sends {@code toMessage} of the keystrokes typed so far whenever a binding of several strokes
     * ({@link OnKey}, {@code mod-k mod-s}) is waiting for the rest of its keys, and of an empty list when it stops
     * waiting (completed, cancelled, timed out or the focus moved): for a status bar that shows {@code ⌘K …}. The
     * first box in the tree with this handler hears it; it is the root's, so it is a window-wide notice.
     *
     * @param toMessage the message for the waiting keystrokes, empty when nothing waits
     * @param <M>       the message type
     */
    record OnChord<M>(java.util.function.Function<java.util.List<Keystroke>, ? extends M> toMessage)
            implements Handler<M> {
        public OnChord {
            Objects.requireNonNull(toMessage, "toMessage");
        }

        /** The message for the waiting {@code typed} keystrokes. */
        public M message(java.util.List<Keystroke> typed) {
            return Objects.requireNonNull(toMessage.apply(java.util.List.copyOf(typed)), "onChord returned null");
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

    /**
     * Sends {@code toMessage} of the drag as the pointer drags this node with the button held: once when it
     * starts, as it moves, and when it ends. The pointer shows a resize cursor over the node, across
     * {@code axis} ({@link Axis#ROW}: left and right, for a splitter between columns; {@link Axis#COLUMN}:
     * up and down). A drag takes the press: the node's pressable ancestors do not get it.
     *
     * @param axis      which way it resizes, for the cursor
     * @param toMessage the message for each step of the drag
     * @param <M>       the message type
     */
    record OnDrag<M>(Axis axis, java.util.function.Function<Drag, ? extends M> toMessage) implements Handler<M> {
        public OnDrag {
            Objects.requireNonNull(axis, "axis");
            Objects.requireNonNull(toMessage, "toMessage");
        }

        /** The message for {@code drag}. */
        public M message(Drag drag) {
            return Objects.requireNonNull(toMessage.apply(drag), "onDrag returned null");
        }
    }

    /**
     * Sends {@code message} on a double click on this node (the second press of a pair). The first press of
     * the pair still reaches {@link OnPress} handlers, as each click does.
     *
     * @param message the message to send
     * @param <M>     the message type
     */
    record OnDoublePress<M>(M message) implements Handler<M> {
        public OnDoublePress {
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * Sends {@code message} in place of the node's {@link OnPress} when it is pressed while exactly {@code modifiers}
     * are held: a Command-click or a Shift-click that adds to a selection. Written as a keystroke's modifiers
     * ({@code mod}, {@code shift}, {@code mod-shift}), where {@code mod} is the platform's command key. A press with
     * other modifiers held sends the {@link OnPress} message as before.
     *
     * @param modifiers the modifiers, as a keystroke writes them
     * @param message   the message to send
     * @param <M>       the message type
     */
    record OnPressHeld<M>(String modifiers, M message) implements Handler<M> {
        public OnPressHeld {
            Objects.requireNonNull(modifiers, "modifiers");
            Objects.requireNonNull(message, "message");
            Keystroke.parse(modifiers + "-a", Platform.MAC); // throws for a modifier that is not one
        }

        /** The modifiers that must be held on {@code platform}. */
        public java.util.Set<Modifier> held(Platform platform) {
            return Keystroke.parse(modifiers + "-a", platform).modifiers();
        }
    }

    /**
     * Sends {@code message} when the middle button (the wheel) goes down on this node: a tab's close, as in browsers
     * and editors. The deepest node with this handler under the pointer gets it; nothing else reacts to the button.
     *
     * @param message the message to send
     * @param <M>     the message type
     */
    record OnMiddlePress<M>(M message) implements Handler<M> {
        public OnMiddlePress {
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * Sends {@code toMessage} of where the pointer is when the user asks for a menu on this node: a click
     * with the secondary button, or a Control-click on macOS. The deepest node with this handler under the
     * pointer gets it. Text inputs under the pointer take focus first, so a menu's Cut, Copy and Paste
     * ({@link PressKeys}) act on them.
     *
     * @param toMessage the message for the point the menu opens at
     * @param <M>       the message type
     */
    record OnContextMenu<M>(java.util.function.Function<Anchor, ? extends M> toMessage) implements Handler<M> {
        public OnContextMenu {
            Objects.requireNonNull(toMessage, "toMessage");
        }

        /** The message for {@code at}. */
        public M message(Anchor at) {
            return Objects.requireNonNull(toMessage.apply(at), "onContextMenu returned null");
        }
    }

    /**
     * Sends {@code toMessage} of where this node is when it is pressed, as {@link OnPress} sends a message: for
     * a button that opens a menu or popover beside itself. The anchor is the node's top-left corner and size.
     *
     * @param toMessage the message for the node's place
     * @param <M>       the message type
     */
    record OnPressAt<M>(java.util.function.Function<Anchor, ? extends M> toMessage) implements Handler<M> {
        public OnPressAt {
            Objects.requireNonNull(toMessage, "toMessage");
        }

        /** The message for {@code at}. */
        public M message(Anchor at) {
            return Objects.requireNonNull(toMessage.apply(at), "onPressAt returned null");
        }
    }

    /**
     * Pressing this node presses {@code keystroke} for the focused node, as an item of the system's menu bar
     * does: for a menu's Cut, Copy, Paste and Select All. Pressable nodes leave focus where it is, so the
     * keystroke reaches the field that had it. Any {@link OnPress} message of the same node is sent too.
     *
     * @param keystroke the keystroke as written, such as {@code mod-c}; checked when the handler is made
     * @param <M>       the message type
     */
    record PressKeys<M>(String keystroke) implements Handler<M> {
        public PressKeys {
            Objects.requireNonNull(keystroke, "keystroke");
            Keystroke.parse(keystroke, Platform.MAC);
        }
    }

    /**
     * Sends {@code toMessage} of {@code true} when the pointer comes onto this box (or onto anything inside it)
     * and of {@code false} when it leaves, like {@code mouseenter} and {@code mouseleave}: for a card that
     * stays open while the pointer is on it. Only pointer moves and leaving the window are noticed: a box that
     * appears under a still pointer does not send.
     *
     * @param toMessage the message for entering ({@code true}) and leaving ({@code false})
     * @param <M>       the message type
     */
    record OnHoverChange<M>(java.util.function.Function<Boolean, ? extends M> toMessage) implements Handler<M> {
        public OnHoverChange {
            Objects.requireNonNull(toMessage, "toMessage");
        }

        /** The message for {@code over}. */
        public M message(boolean over) {
            return Objects.requireNonNull(toMessage.apply(over), "onHoverChange returned null");
        }
    }

    /**
     * Sends {@code toMessage} of a zoom gesture over this box ({@link Pinch}): a trackpad pinch, or the wheel with
     * the command key held. The deepest box under the pointer that takes it gets it; with the command key a box
     * that does not lets the wheel scroll.
     *
     * @param toMessage the message for a gesture's step
     * @param <M>       the message type
     */
    record OnZoom<M>(java.util.function.Function<Pinch, ? extends M> toMessage) implements Handler<M> {
        public OnZoom {
            Objects.requireNonNull(toMessage, "toMessage");
        }

        /** The message for {@code pinch}. */
        public M message(Pinch pinch) {
            return Objects.requireNonNull(toMessage.apply(pinch), "onZoom returned null");
        }
    }
}
