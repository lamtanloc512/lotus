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
 *   <li>A drag goes down on a node with {@link lotus.api.Handler.OnDrag}, follows the pointer while the button
 *       is held and ends when it comes up, sending the distance from the start each time.</li>
 *   <li>A secondary click (Control-click on macOS) sends the menu message of the deepest node under it with
 *       {@link lotus.api.Handler.OnContextMenu}.</li>
 *   <li>The cursor is an I-beam over text inputs, a hand over pressable nodes, a resize arrow over draggable
 *       ones and an arrow elsewhere; a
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
        TEXT,
        /** Over something dragged left and right: a splitter between columns. */
        RESIZE_COLUMN,
        /** Over something dragged up and down. */
        RESIZE_ROW
    }

    /**
     * Where the pointer machine is.
     *
     * @param <M> the message type
     */
    public sealed interface State<M> permits Idle, Pressing, Dragging {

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
     * Pressed down on {@code target}, not released yet. A target that also takes drags becomes a drag once the
     * pointer moves {@link #SLOP} from where the button went down.
     *
     * @param target the pressable node the press began on
     * @param cursor the cursor shape shown
     * @param origin where the button went down
     * @param within the box of the target's parent
     * @param <M>    the message type
     */
    public record Pressing<M>(LayoutBox<M> target, Cursor cursor, Point origin, lotus.api.Drag.Room within)
            implements State<M> {
        public Pressing {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(cursor, "cursor");
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(within, "within");
        }
    }

    /** How far the pointer moves with the button down on a node that is pressed or dragged before it is a drag. */
    public static final float SLOP = 4;

    /**
     * Dragging {@code target} since the button went down at {@code origin}.
     *
     * @param target the draggable node
     * @param drag   its drag handler
     * @param origin where the button went down
     * @param cursor the cursor shape shown
     * @param within the box of the dragged node's parent when the drag started
     * @param <M>    the message type
     */
    public record Dragging<M>(LayoutBox<M> target, lotus.api.Handler.OnDrag<M> drag, Point origin, Cursor cursor,
                              lotus.api.Drag.Room within) implements State<M> {
        public Dragging {
            Objects.requireNonNull(within, "within");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(drag, "drag");
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(cursor, "cursor");
        }
    }

    /** The deepest node under {@code at} that can be dragged, with its handler. */
    static <M> Optional<Dragging<M>> draggableAt(Measured<M> measured, Point at) {
        var path = HitTest.path(measured, at);
        for (int i = path.size() - 1; i >= 0; i--) {
            var box = path.get(i);
            if (box.content() instanceof lotus.api.Node.Box<M> b && !HitTest.pressable(box)) {
                for (var h : b.handlers()) {
                    if (h instanceof lotus.api.Handler.OnDrag<M> d) {
                        var parent = i > 0 ? path.get(i - 1).bounds() : box.bounds();
                        return Optional.of(new Dragging<>(box, d, at, d.axis() == lotus.api.Axis.COLUMN
                                ? Cursor.RESIZE_ROW : Cursor.RESIZE_COLUMN, new lotus.api.Drag.Room(parent.x(),
                                parent.y(), parent.width(), parent.height())));
                    }
                }
            }
            if (HitTest.pressable(box)) {
                return Optional.empty(); // a pressable node nearer the pointer takes it
            }
        }
        return Optional.empty();
    }

    /** Raw pointer input, in logical pixels. */
    public sealed interface Event permits Move, Down, Up, SecondaryDown, Leave {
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

    /** The secondary button went down at {@code at} (or Control and the primary button, on macOS): a menu. */
    public record SecondaryDown(Point at) implements Event {
    }

    /** The pointer left the window. */
    public record Leave() implements Event {
    }

    /**
     * Something for the host to do.
     *
     * @param <M> the message type
     */
    public sealed interface Effect<M> permits Send, SetCursor, PressKeys {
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
     * Press {@code keystroke} for the focused node: a pressed menu item's {@link lotus.api.Handler.PressKeys}.
     *
     * @param keystroke the keystroke as written
     * @param <M>       the message type
     */
    public record PressKeys<M>(String keystroke) implements Effect<M> {
    }

    /** The message of the deepest node under {@code at} with a menu, for that point. */
    static <M> Optional<M> contextMenuAt(Measured<M> measured, Point at) {
        var path = HitTest.path(measured, at);
        var window = measured.root().bounds();
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).content() instanceof lotus.api.Node.Box<M> b) {
                for (var h : b.handlers()) {
                    if (h instanceof lotus.api.Handler.OnContextMenu<M> menu) {
                        return Optional.of(menu.message(new lotus.api.Anchor(at.x(), at.y(), window.width(),
                                window.height())));
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** The drag handler of {@code box}, if it has one. */
    private static <M> Optional<lotus.api.Handler.OnDrag<M>> dragOf(LayoutBox<M> box) {
        if (box.content() instanceof lotus.api.Node.Box<M> b) {
            for (var h : b.handlers()) {
                if (h instanceof lotus.api.Handler.OnDrag<M> d) {
                    return Optional.of(d);
                }
            }
        }
        return Optional.empty();
    }

    /** The box of {@code box}'s parent in the frame (its own when it is the root). */
    private static <M> lotus.api.Drag.Room parentOf(Measured<M> measured, LayoutBox<M> box) {
        var path = HitTest.path(measured, new Point(box.bounds().x() + box.bounds().width() / 2,
                box.bounds().y() + box.bounds().height() / 2));
        var r = box.bounds();
        for (int i = 1; i < path.size(); i++) {
            if (path.get(i).content() == box.content()) {
                r = path.get(i - 1).bounds();
                break;
            }
        }
        return new lotus.api.Drag.Room(r.x(), r.y(), r.width(), r.height());
    }

    /** The keys of the keyed nodes under {@code at}, innermost first. */
    static <M> List<Object> keysAt(Measured<M> measured, Point at) {
        var path = HitTest.path(measured, at);
        var out = new java.util.ArrayList<Object>();
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).node() instanceof lotus.api.Node.Keyed<M> k) {
                out.add(k.key().value());
            }
        }
        return out;
    }

    /** The message of the deepest node under {@code at} that takes double clicks. */
    static <M> Optional<M> doublePressAt(Measured<M> measured, Point at) {
        var path = HitTest.path(measured, at);
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).content() instanceof lotus.api.Node.Box<M> b) {
                for (var h : b.handlers()) {
                    if (h instanceof lotus.api.Handler.OnDoublePress<M>(var message)) {
                        return Optional.of(message);
                    }
                }
            }
        }
        return Optional.empty();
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
        @SuppressWarnings("unchecked")
        var drag = draggableAt((Measured<Object>) measured, at);
        if (drag.isPresent()) {
            return drag.get().cursor();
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
                if (state instanceof Pressing<M> p && Math.hypot(at.x() - p.origin().x(), at.y() - p.origin().y()) >= SLOP
                        && dragOf(p.target()).isPresent()) { // a press on a node that is dragged becomes a drag
                    var drag = dragOf(p.target()).get();
                    var d = new Dragging<>(p.target(), drag, p.origin(), p.cursor(), p.within());
                    var o = p.origin();
                    yield new Step<>(d, List.of(
                            new Send<>(drag.message(new lotus.api.Drag(lotus.api.Drag.Phase.START, 0, 0, o.x(), o.y(),
                                    p.within(), keysAt(measured, o)))),
                            new Send<>(drag.message(new lotus.api.Drag(lotus.api.Drag.Phase.MOVE, at.x() - o.x(),
                                    at.y() - o.y(), at.x(), at.y(), p.within(), keysAt(measured, at))))));
                }
                if (state instanceof Dragging<M> d) { // the cursor keeps its resize shape for the whole drag
                    var moved = new lotus.api.Drag(lotus.api.Drag.Phase.MOVE, at.x() - d.origin().x(), at.y() - d.origin().y(),
                            at.x(), at.y(), d.within(), keysAt(measured, at));
                    yield new Step<>(d, List.of(new Send<>(d.drag().message(moved))));
                }
                var cursor = cursorAt(measured, at);
                var next = switch (state) {
                    case Idle<M> _ -> new Idle<M>(cursor);
                    case Pressing<M> p -> new Pressing<>(p.target(), cursor, p.origin(), p.within());
                    case Dragging<M> d -> d;
                };
                yield new Step<>(next, cursor == state.cursor() ? List.of() : List.of(new SetCursor<>(cursor)));
            }
            case Down(var at) -> {
                var drag = draggableAt(measured, at);
                if (drag.isPresent()) {
                    var d = drag.get();
                    var started = d.drag().message(new lotus.api.Drag(lotus.api.Drag.Phase.START, 0, 0, at.x(), at.y(),
                            d.within(), keysAt(measured, at)));
                    var effects = new java.util.ArrayList<Effect<M>>();
                    effects.add(new Send<>(started));
                    if (d.cursor() != state.cursor()) {
                        effects.add(new SetCursor<>(d.cursor()));
                    }
                    yield new Step<>(d, effects);
                }
                Optional<LayoutBox<M>> target = HitTest.pressableAt(measured, at);
                yield new Step<>(target.<State<M>>map(t -> new Pressing<>(t, state.cursor(), at, parentOf(measured, t)))
                        .orElse(state), List.of());
            }
            case Up(var at) when state instanceof Dragging<M> d -> {
                var ended = new lotus.api.Drag(lotus.api.Drag.Phase.END, at.x() - d.origin().x(), at.y() - d.origin().y(),
                        at.x(), at.y(), d.within(), keysAt(measured, at));
                var cursor = cursorAt(measured, at);
                var effects = new java.util.ArrayList<Effect<M>>();
                effects.add(new Send<>(d.drag().message(ended)));
                if (cursor != d.cursor()) {
                    effects.add(new SetCursor<>(cursor));
                }
                yield new Step<>(new Idle<>(cursor), effects);
            }
            case Up(var at) -> {
                var idle = new Idle<M>(state.cursor());
                if (!(state instanceof Pressing<M>(var target, var _, var _, var _))) {
                    yield new Step<>(idle, List.of());
                }
                var released = HitTest.pressableAt(measured, at);
                var window = measured.root().bounds();
                var message = HitTest.pressMessage(target, window);
                boolean same = released.isPresent() && message.isPresent()
                        && released.get().bounds().equals(target.bounds())
                        && HitTest.pressMessage(released.get(), window).equals(message);
                if (!same) {
                    yield new Step<>(idle, List.of());
                }
                var effects = new java.util.ArrayList<Effect<M>>();
                effects.add(new Send<>(message.get()));
                if (target.content() instanceof lotus.api.Node.Box<M> b) {
                    for (var h : b.handlers()) {
                        if (h instanceof lotus.api.Handler.PressKeys<M>(var keystroke)) {
                            effects.add(new PressKeys<>(keystroke));
                        }
                    }
                }
                yield new Step<>(idle, effects);
            }
            case SecondaryDown(var at) -> new Step<>(state instanceof Dragging<M> ? state : new Idle<>(state.cursor()),
                    contextMenuAt(measured, at).<List<Effect<M>>>map(msg -> List.of(new Send<>(msg))).orElse(List.of()));
            case Leave _ when state instanceof Dragging<M> d -> new Step<>(d, List.of()); // the drag goes on outside
            case Leave _ -> new Step<>(new Idle<>(Cursor.ARROW),
                    state.cursor() == Cursor.ARROW ? List.of() : List.of(new SetCursor<>(Cursor.ARROW)));
        };
    }
}
