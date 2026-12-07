package lotus.core;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The pointer as an explicit state machine: presses and drags, from raw pointer events and the
 * frame on screen. Pure: {@link #step} returns effects for the host to perform, it performs none.
 *
 * <ul>
 *   <li>A press is a down and an up on the same pressable node: then its message is sent, once. Releasing
 *       elsewhere, or leaving the window, cancels it.</li>
 *   <li>A drag goes down on a node with {@link lotus.api.Handler.OnDrag}, follows the pointer while the button
 *       is held and ends when it comes up, sending the distance from the start each time.</li>
 *   <li>A secondary click (Control-click on macOS) sends the menu message of the deepest node under it with
 *       {@link lotus.api.Handler.OnContextMenu}.</li>
 * </ul>
 *
 * <p>The mouse pointer's shape is not decided here: {@link Cursors} reads it off the frame and the state, after
 * every event.
 */
public final class Pointer {

    private Pointer() {
    }

    /**
     * Where the pointer machine is.
     *
     * @param <M> the message type
     */
    public sealed interface State<M> permits Idle, Pressing, Dragging, Panning, Thumbing {
    }

    /**
     * Not pressing.
     *
     * @param <M> the message type
     */
    public record Idle<M>() implements State<M> {
    }

    /**
     * Pressed down on {@code target}, not released yet. A target that also takes drags becomes a drag once the
     * pointer moves {@link #SLOP} from where the button went down.
     *
     * @param target the pressable node the press began on
     * @param origin where the button went down
     * @param within the box of the target's parent
     * @param place  where the target stood on screen
     * @param <M>    the message type
     */
    public record Pressing<M>(LayoutBox<M> target, Point origin, lotus.api.Drag.Room within, Rect place)
            implements State<M> {
        public Pressing {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(within, "within");
            Objects.requireNonNull(place, "place");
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
     * @param within the box of the dragged node's parent when the drag started
     * @param <M>    the message type
     */
    public record Dragging<M>(LayoutBox<M> target, lotus.api.Handler.OnDrag<M> drag, Point origin,
                              lotus.api.Drag.Room within) implements State<M> {
        public Dragging {
            Objects.requireNonNull(within, "within");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(drag, "drag");
            Objects.requireNonNull(origin, "origin");
        }
    }

    /**
     * Panning the scrolling box {@code target} names, one that pans ({@link lotus.api.Style#pans}), since the button
     * went down on it; {@code last} is where the pointer was at the step before, so the runtime scrolls the box by each
     * step's movement. The box is held by its id, so a view built again during the pan keeps it. It sends nothing, and
     * ends only when the button comes up.
     *
     * @param <M> the message type
     */
    public record Panning<M>(NodeId target, Point last) implements State<M> {
        public Panning {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(last, "last");
        }
    }

    /**
     * Holding the thumb of {@code box}'s scrollbar, sideways ({@code across}) or not, since the button went down on it;
     * {@code grip} is how far along the thumb the pointer took it, so the thumb keeps that point under the pointer. It
     * sends nothing, and goes on when the pointer leaves the window.
     *
     * @param <M> the message type
     */
    public record Thumbing<M>(NodeId box, boolean across, float grip) implements State<M> {
        public Thumbing {
            Objects.requireNonNull(box, "box");
        }
    }

    /**
     * The scrolling box that pans under {@code at}: the deepest box on the path to it with {@link lotus.api.Style#pans},
     * unless a node nearer the pointer is pressed or dragged.
     */
    static <M> Optional<Panning<M>> pannableAt(Measured<M> measured, Point at) {
        var path = HitTest.path(measured, at);
        for (int i = path.size() - 1; i >= 0; i--) {
            var box = path.get(i);
            if (HitTest.pressable(box) || dragOf(box).isPresent()) {
                return Optional.empty();
            }
            if (box.content() instanceof lotus.api.Node.Box<M> b && b.style().pans().orElse(false)) {
                for (var e : Scrolling.boxes(measured).entrySet()) {
                    if (e.getValue().content() == box.content()) {
                        return Optional.of(new Panning<>(e.getKey(), at));
                    }
                }
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /** The shape the pointer keeps for the whole of a drag: resize arrows along the axis it moves on. */
    public static lotus.api.Cursor shape(lotus.api.Handler.OnDrag<?> drag) {
        return drag.axis() == lotus.api.Axis.COLUMN ? lotus.api.Cursor.RESIZE_ROW : lotus.api.Cursor.RESIZE_COLUMN;
    }

    /**
     * The shape the pointer keeps for the whole of drag {@code d}: the dragged box's own cursor when its style sets
     * one; else, for a box that is also pressed (a tab moved to another place), the arrow, since nothing is resized;
     * else resize arrows along the axis ({@link #shape(lotus.api.Handler.OnDrag)}), as a splitter's.
     */
    public static lotus.api.Cursor shape(Dragging<?> d) {
        if (d.target().content() instanceof lotus.api.Node.Box<?> b && b.style().cursor().isPresent()) {
            return b.style().cursor().get();
        }
        return HitTest.pressable(d.target()) ? lotus.api.Cursor.ARROW : shape(d.drag());
    }

    /** The deepest node under {@code at} that can be dragged, with its handler. */
    static <M> Optional<Dragging<M>> draggableAt(Measured<M> measured, Point at) {
        var path = HitTest.path(measured, at);
        for (int i = path.size() - 1; i >= 0; i--) {
            var box = path.get(i);
            if (box.content() instanceof lotus.api.Node.Box<M> b && !HitTest.pressable(box)) {
                for (var h : b.handlers()) {
                    if (h instanceof lotus.api.Handler.OnDrag<M> d) {
                        var parent = measured.screen(path, i > 0 ? i - 1 : i);
                        return Optional.of(new Dragging<>(box, d, at, new lotus.api.Drag.Room(parent.x(),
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
    public sealed interface Event permits Move, Down, Up, SecondaryDown, MiddleDown, Leave {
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

    /** The middle button (the wheel) went down at {@code at}. */
    public record MiddleDown(Point at) implements Event {
    }

    /** The pointer left the window. */
    public record Leave() implements Event {
    }

    /**
     * Something for the host to do.
     *
     * @param <M> the message type
     */
    public sealed interface Effect<M> permits Send, PressKeys {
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

    /** The message of the deepest node under {@code at} that takes the middle button. */
    static <M> Optional<M> middleAt(Measured<M> measured, Point at) {
        var path = HitTest.path(measured, at);
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).content() instanceof lotus.api.Node.Box<M> b) {
                for (var h : b.handlers()) {
                    if (h instanceof lotus.api.Handler.OnMiddlePress<M>(var message)) {
                        return Optional.of(message);
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** The message of the deepest box under {@code at} that takes a zoom gesture growing by {@code factor}. */
    static <M> Optional<M> zoomAt(Measured<M> measured, Point at, float factor) {
        var path = HitTest.path(measured, at);
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).content() instanceof lotus.api.Node.Box<M> b) {
                for (var h : b.handlers()) {
                    if (h instanceof lotus.api.Handler.OnZoom<M> zoom) {
                        var r = measured.screen(path, i);
                        return Optional.of(zoom.message(new lotus.api.Pinch(factor, at.x() - r.x(), at.y() - r.y(),
                                r.width(), r.height())));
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

    /** A press beginning at {@code at}: the deepest pressable node under it, where it stands and its parent's box. */
    private static <M> Optional<Pressing<M>> pressingAt(Measured<M> measured, Point at) {
        var path = HitTest.path(measured, at);
        for (int i = path.size() - 1; i >= 0; i--) {
            if (HitTest.pressable(path.get(i))) {
                var r = measured.screen(path, i > 0 ? i - 1 : i);
                return Optional.of(new Pressing<>(path.get(i), at, new lotus.api.Drag.Room(r.x(), r.y(), r.width(),
                        r.height()), measured.screen(path, i)));
            }
        }
        return Optional.empty();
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

    /** The state before any input: idle. */
    public static <M> State<M> initial() {
        return new Idle<>();
    }

    /** Feeds {@code event} to the machine in {@code state}, against the frame {@code measured} on screen. */
    public static <M> Step<M> step(State<M> state, Event event, Measured<M> measured) {
        return step(state, event, measured, java.util.Set.of(), lotus.api.Platform.MAC);
    }

    /**
     * Feeds {@code event} to the machine in {@code state}, against the frame {@code measured} on screen, with the
     * modifiers {@code held} on {@code platform}: a press released with them held sends its
     * {@link lotus.api.Handler.OnPressHeld} message.
     */
    public static <M> Step<M> step(State<M> state, Event event, Measured<M> measured, java.util.Set<lotus.api.Modifier> held,
                                   lotus.api.Platform platform) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(measured, "measured");
        return switch (event) {
            case Move(var at) -> {
                if (state instanceof Pressing<M> p && Math.hypot(at.x() - p.origin().x(), at.y() - p.origin().y()) >= SLOP
                        && dragOf(p.target()).isPresent()) { // a press on a node that is dragged becomes a drag
                    var drag = dragOf(p.target()).get();
                    var d = new Dragging<>(p.target(), drag, p.origin(), p.within());
                    var o = p.origin();
                    yield new Step<>(d, List.of(
                            new Send<>(drag.message(new lotus.api.Drag(lotus.api.Drag.Phase.START, 0, 0, o.x(), o.y(),
                                    p.within(), keysAt(measured, o)))),
                            new Send<>(drag.message(new lotus.api.Drag(lotus.api.Drag.Phase.MOVE, at.x() - o.x(),
                                    at.y() - o.y(), at.x(), at.y(), p.within(), keysAt(measured, at))))));
                }
                if (state instanceof Panning<M> p) {
                    yield new Step<>(new Panning<>(p.target(), at), List.of());
                }
                if (state instanceof Dragging<M> d) {
                    var moved = new lotus.api.Drag(lotus.api.Drag.Phase.MOVE, at.x() - d.origin().x(), at.y() - d.origin().y(),
                            at.x(), at.y(), d.within(), keysAt(measured, at));
                    yield new Step<>(d, List.of(new Send<>(d.drag().message(moved))));
                }
                yield new Step<>(state, List.of());
            }
            case Down(var at) -> {
                var drag = draggableAt(measured, at);
                if (drag.isPresent()) {
                    var d = drag.get();
                    var started = d.drag().message(new lotus.api.Drag(lotus.api.Drag.Phase.START, 0, 0, at.x(), at.y(),
                            d.within(), keysAt(measured, at)));
                    yield new Step<>(d, List.of(new Send<>(started)));
                }
                var pressing = pressingAt(measured, at);
                if (pressing.isPresent()) {
                    yield new Step<>(pressing.get(), List.of());
                }
                yield new Step<>(pannableAt(measured, at).<State<M>>map(p -> p).orElse(state), List.of());
            }
            case Up(var at) when state instanceof Dragging<M> d -> {
                var ended = new lotus.api.Drag(lotus.api.Drag.Phase.END, at.x() - d.origin().x(), at.y() - d.origin().y(),
                        at.x(), at.y(), d.within(), keysAt(measured, at));
                yield new Step<>(new Idle<>(), List.of(new Send<>(d.drag().message(ended))));
            }
            case Up(var at) -> {
                var idle = new Idle<M>();
                if (!(state instanceof Pressing<M>(var target, var _, var _, var place))) {
                    yield new Step<>(idle, List.of());
                }
                var released = pressingAt(measured, at);
                var window = measured.root().bounds();
                var message = HitTest.pressMessage(target, place, window, held, platform);
                boolean same = released.isPresent() && message.isPresent()
                        && released.get().place().equals(place)
                        && HitTest.pressMessage(released.get().target(), place, window, held, platform).equals(message);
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
            case SecondaryDown(var at) -> new Step<>(state instanceof Dragging<M> ? state : new Idle<>(),
                    contextMenuAt(measured, at).<List<Effect<M>>>map(msg -> List.of(new Send<>(msg))).orElse(List.of()));
            case MiddleDown(var at) -> new Step<>(state,
                    middleAt(measured, at).<List<Effect<M>>>map(msg -> List.of(new Send<>(msg))).orElse(List.of()));
            case Leave _ when state instanceof Dragging<M> d -> new Step<>(d, List.of()); // the drag goes on outside
            case Leave _ when state instanceof Panning<M> p -> new Step<>(p, List.of()); // so does a pan
            case Leave _ when state instanceof Thumbing<M> t -> new Step<>(t, List.of());
            case Leave _ -> new Step<>(new Idle<>(), List.of());
        };
    }
}
