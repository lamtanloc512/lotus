package lotus.core;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The pointer as an explicit state machine: presses and the cursor shape, from raw pointer events and the
 * frame on screen. Pure: {@link #step} returns effects for the host to perform, it performs none.
 *
 * <ul>
 *   <li>A press is a down and an up on the same pressable node: then its message is sent, once. Releasing
 *       elsewhere, or leaving the window, cancels it.</li>
 *   <li>The cursor is an I-beam over text inputs, a hand over pressable nodes and an arrow elsewhere; a
 *       {@link SetCursor} effect is emitted only when the shape changes.</li>
 * </ul>
 */
public final class Pointer {

    private Pointer() {
    }

    /** Cursor shapes. */
    public enum Cursor {
        /** The default pointer. */
        ARROW,
        /** Over something that can be pressed. */
        HAND,
        /** Over a text input: the I-beam. */
        TEXT
    }

    /**
     * Where the pointer machine is.
     *
     * @param <M> the message type
     */
    public sealed interface State<M> permits Idle, Pressing {

        /** The cursor shape currently shown. */
        Cursor cursor();
    }

    /**
     * Not pressing.
     *
     * @param cursor the cursor shape shown
     * @param <M>    the message type
     */
    public record Idle<M>(Cursor cursor) implements State<M> {
        public Idle {
            Objects.requireNonNull(cursor, "cursor");
        }
    }

    /**
     * Pressed down on {@code target}, not released yet.
     *
     * @param target the pressable node the press began on
     * @param cursor the cursor shape shown
     * @param <M>    the message type
     */
    public record Pressing<M>(LayoutBox<M> target, Cursor cursor) implements State<M> {
        public Pressing {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(cursor, "cursor");
        }
    }

    /** Raw pointer input, in logical pixels. */
    public sealed interface Event permits Move, Down, Up, Leave {
    }

    /** The pointer moved to {@code at}. */
    public record Move(Point at) implements Event {
    }

    /** The primary button went down at {@code at}. */
    public record Down(Point at) implements Event {
    }

    /** The primary button came up at {@code at}. */
    public record Up(Point at) implements Event {
    }

    /** The pointer left the window. */
    public record Leave() implements Event {
    }

    /**
     * Something for the host to do.
     *
     * @param <M> the message type
     */
    public sealed interface Effect<M> permits Send, SetCursor {
    }

    /**
     * Queue {@code message} for the next frame.
     *
     * @param message the message
     * @param <M>     the message type
     */
    public record Send<M>(M message) implements Effect<M> {
    }

    /**
     * Show {@code cursor}.
     *
     * @param cursor the cursor shape
     * @param <M>    the message type
     */
    public record SetCursor<M>(Cursor cursor) implements Effect<M> {
    }

    /**
     * The next state and its effects.
     *
     * @param state   the next state
     * @param effects what the host must do, in order
     * @param <M>     the message type
     */
    public record Step<M>(State<M> state, List<Effect<M>> effects) {
        public Step {
            Objects.requireNonNull(state, "state");
            effects = List.copyOf(effects);
        }
    }

    /** The state before any input: idle, arrow cursor. */
    public static <M> State<M> initial() {
        return new Idle<>(Cursor.ARROW);
    }

    /** The cursor shape over {@code at}: I-beam over a text input, hand over a pressable, else arrow. */
    public static Cursor cursorAt(Measured<?> measured, Point at) {
        var path = HitTest.path(measured, at);
        if (!path.isEmpty() && (path.getLast().content() instanceof lotus.api.Node.Input<?>
                || path.getLast().content() instanceof lotus.api.Node.Editor<?>)) {
            return Cursor.TEXT;
        }
        return HitTest.pressableAt(measured, at).isPresent() ? Cursor.HAND : Cursor.ARROW;
    }

    /** Feeds {@code event} to the machine in {@code state}, against the frame {@code measured} on screen. */
    public static <M> Step<M> step(State<M> state, Event event, Measured<M> measured) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(measured, "measured");
        return switch (event) {
            case Move(var at) -> {
                var cursor = cursorAt(measured, at);
                var next = switch (state) {
                    case Idle<M> _ -> new Idle<M>(cursor);
                    case Pressing<M>(var target, var _) -> new Pressing<>(target, cursor);
                };
                yield new Step<>(next, cursor == state.cursor() ? List.of() : List.of(new SetCursor<>(cursor)));
            }
            case Down(var at) -> {
                Optional<LayoutBox<M>> target = HitTest.pressableAt(measured, at);
                yield new Step<>(target.<State<M>>map(t -> new Pressing<>(t, state.cursor())).orElse(state), List.of());
            }
            case Up(var at) -> {
                var idle = new Idle<M>(state.cursor());
                if (!(state instanceof Pressing<M>(var target, var _))) {
                    yield new Step<>(idle, List.of());
                }
                var released = HitTest.pressableAt(measured, at);
                var message = HitTest.pressMessage(target);
                boolean same = released.isPresent() && message.isPresent()
                        && released.get().bounds().equals(target.bounds())
                        && HitTest.pressMessage(released.get()).equals(message);
                yield new Step<>(idle, same ? List.of(new Send<>(message.get())) : List.of());
            }
            case Leave _ -> new Step<>(new Idle<>(Cursor.ARROW),
                    state.cursor() == Cursor.ARROW ? List.of() : List.of(new SetCursor<>(Cursor.ARROW)));
        };
    }
}
