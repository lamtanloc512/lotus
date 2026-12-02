package lotus.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.ScrollAnchor;

/**
 * Everything a user does with mouse and keyboard, as one pure state machine: presses ({@link Pointer}),
 * focus, key bindings and text editing. Hosts feed it raw events and perform the effects it returns; they
 * hold no behaviour of their own, so the headless host and a real window act the same.
 *
 * <p><b>Focus.</b> Text inputs and pressable boxes take focus. Tab and Shift+Tab move it in tree order
 * (Tab into a field selects its text); clicking a field focuses it and places the caret; clicking empty
 * space blurs; clicking a button leaves focus where it is (as macOS does, so a Send button keeps the
 * composer focused). A field marked {@code autofocus} takes focus while nothing has it, until the user
 * blurs by clicking away. Focus follows a node by its {@link NodeId}, so it survives re-renders.
 *
 * <p><b>Keys.</b> A focused text input keeps its editing shortcuts ({@link EditKeys}) and typing keys
 * (printable without Control or Command) for itself; while an input method is composing, it keeps every
 * key. Any other key goes to the {@link lotus.api.Handler.OnKey} bindings on the path from the focused
 * node up to the root, deepest first, and the first match sends its message. Unbound, Tab moves focus and
 * Enter or Space presses a focused button.
 *
 * <p><b>Text.</b> Typed text arrives separately from keys ({@link TextInput}), as the operating system's
 * text system produces it, so dead keys and layouts work. Every change to a field's text sends the
 * field's {@code onChange} message; after the next frame, {@link Refresh} adopts whatever value the
 * program kept.
 *
 * <p><b>Scrolling.</b> Each scrolling box ({@link lotus.api.Style#scrollY}) has an offset here, never in the
 * program's state, so scrolling re-places and repaints but never re-runs {@code view}. The wheel scrolls
 * the innermost box under the pointer that can still move that way (then its ancestors). Unbound
 * ↑ ↓ Page Up, Page Down, Home and End scroll the box around the focus, else the one under the pointer,
 * else the first that overflows. Tab scrolls the box around the newly focused node to show it. A box
 * anchored at its {@link lotus.api.ScrollAnchor#END end} stays at its end while the user is there.
 * Every function here works on the tree as placed on screen ({@link #placed}).
 */
public final class Interaction {

    /** The caret's width in logical pixels. */
    public static final float CARET_WIDTH = 1.5f;

    private Interaction() {
    }

    /**
     * The machine's state.
     *
     * @param pointer     the press machine
     * @param focus       the focused node, if any
     * @param selecting   the mouse button went down in the focused field and is still held
     * @param shortcut    the last key was this shortcut: drop its own character if the system still sends it
     * @param blurred     the user clicked away: autofocus stays off
     * @param scroll      the scroll position of each box the user scrolled
     * @param hover       where the pointer is, if over the window
     * @param <M>         the message type
     */
    public record State<M>(Pointer.State<M> pointer, Optional<Focus> focus, boolean selecting,
                           Optional<KeyCode> shortcut, boolean blurred, Map<NodeId, Scroll> scroll,
                           Optional<Point> hover) {
        public State {
            Objects.requireNonNull(pointer, "pointer");
            Objects.requireNonNull(focus, "focus");
            Objects.requireNonNull(shortcut, "shortcut");
            scroll = Map.copyOf(scroll);
            Objects.requireNonNull(hover, "hover");
        }

        State<M> withScroll(Map<NodeId, Scroll> scroll) {
            return new State<>(pointer, focus, selecting, shortcut, blurred, scroll, hover);
        }

        /** {@code true} while a text input has focus: the host turns on the system's text input. */
        public boolean editing() {
            return focus.flatMap(Focus::edit).isPresent();
        }
    }

    /**
     * The focused node.
     *
     * @param id      where it is
     * @param visible draw the focus ring (focus came from the keyboard, or it is a text field)
     * @param edit    the field's editing state, if it is a text input
     */
    public record Focus(NodeId id, boolean visible, Optional<TextEdit> edit) {
        public Focus {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(edit, "edit");
        }
    }

    /**
     * Where the user left a scrolling box.
     *
     * @param offset how far its content is moved up
     * @param pinned it was at its end, so an {@link lotus.api.ScrollAnchor#END}-anchored box follows new
     *               content
     */
    public record Scroll(float offset, boolean pinned) {
    }

    /** Raw input, in logical pixels. */
    public sealed interface Event permits PointerInput, Wheel, KeyDown, TextInput, Compose, Paste, Refresh {
    }

    /**
     * The wheel or trackpad scrolled by ({@code dx}, {@code dy}) logical pixels over {@code at}; positive
     * {@code dy} moves toward the end (content goes up), as dragging a scrollbar down does.
     */
    public record Wheel(Point at, float dx, float dy) implements Event {
    }

    /** A mouse event. */
    public record PointerInput(Pointer.Event event) implements Event {
    }

    /** A key went down (repeats arrive as further key downs). */
    public record KeyDown(Keystroke keystroke) implements Event {
    }

    /**
     * The text system committed {@code text}, replacing {@code [replaceStart, replaceEnd)} of the field when
     * that is a valid range (negative when it is not).
     */
    public record TextInput(String text, int replaceStart, int replaceEnd) implements Event {
        public TextInput {
            Objects.requireNonNull(text, "text");
        }

        /** Plain typing: {@code text} at the caret. */
        public static TextInput of(String text) {
            return new TextInput(text, -1, -1);
        }
    }

    /** An input method shows {@code text} uncommitted, its cursor at {@code cursor}; empty text cancels. */
    public record Compose(String text, int cursor, int replaceStart, int replaceEnd) implements Event {
        public Compose {
            Objects.requireNonNull(text, "text");
        }
    }

    /** The clipboard's text, answering a {@link RequestPaste}. */
    public record Paste(String text) implements Event {
        public Paste {
            Objects.requireNonNull(text, "text");
        }
    }

    /** A new frame is on screen: forget nodes that are gone, adopt the program's values, autofocus. */
    public record Refresh() implements Event {
    }

    /**
     * Something for the host to do.
     *
     * @param <M> the message type
     */
    public sealed interface Effect<M> permits Send, SetCursor, Copy, RequestPaste, TextInputEnabled {
    }

    /** Queue {@code message} for the next frame. */
    public record Send<M>(M message) implements Effect<M> {
    }

    /** Show {@code cursor}. */
    public record SetCursor<M>(Pointer.Cursor cursor) implements Effect<M> {
    }

    /** Put {@code text} on the clipboard. */
    public record Copy<M>(String text) implements Effect<M> {
    }

    /** Read the clipboard and feed its text back as {@link Paste}. */
    public record RequestPaste<M>() implements Effect<M> {
    }

    /** Turn the system's text input (and IME) on while a field is focused, off otherwise. */
    public record TextInputEnabled<M>(boolean enabled) implements Effect<M> {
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

    /** Nothing focused, nothing pressed. */
    public static <M> State<M> initial() {
        return new State<>(Pointer.initial(), Optional.empty(), false, Optional.empty(), false, Map.of(),
                Optional.empty());
    }

    /**
     * Feeds {@code event} to the machine in {@code state}.
     *
     * @param measured the frame on screen
     * @param text     measures text, to map clicks to caret positions
     * @param platform whose editing shortcuts apply
     */
    public static <M> Step<M> step(State<M> state, Event event, Measured<M> laidOut, TextMeasurer text,
                                   Platform platform) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(laidOut, "laidOut");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(platform, "platform");
        var out = new ArrayList<Effect<M>>();
        var measured = placed(state, laidOut);
        var next = switch (event) {
            case PointerInput(var e) -> pointer(state, e, measured, text, out);
            case Wheel(var at, var _, var dy) -> wheel(state, at, dy, laidOut, measured);
            case KeyDown(var k) -> key(state, k, laidOut, measured, platform, out);
            case TextInput(var t, var start, var end) -> {
                var typed = new State<>(state.pointer(), state.focus(), state.selecting(), Optional.empty(),
                        state.blurred(), state.scroll(), state.hover());
                boolean stray = state.shortcut().map(k -> k.token().equalsIgnoreCase(t)).orElse(false);
                yield stray ? typed : edit(typed, measured, out, e -> e.commit(t, start, end));
            }
            case Compose(var t, var cursor, var start, var end) -> edit(state, measured, out,
                    e -> e.compose(t, cursor, start, end));
            case Paste(var t) -> edit(state, measured, out, e -> e.insert(t));
            case Refresh() -> refresh(state, laidOut, measured);
        };
        if (next.editing() != state.editing()) {
            out.add(new TextInputEnabled<>(next.editing()));
        }
        return new Step<>(next, out);
    }

    // ---- mouse ------------------------------------------------------------------------------

    private static <M> State<M> pointer(State<M> s, Pointer.Event e, Measured<M> measured, TextMeasurer text,
                                        List<Effect<M>> out) {
        var press = Pointer.step(s.pointer(), e, measured);
        for (var effect : press.effects()) {
            switch (effect) {
                case Pointer.Send<M>(var message) -> out.add(new Send<>(message));
                case Pointer.SetCursor<M>(var cursor) -> out.add(new SetCursor<>(cursor));
            }
        }
        var focus = s.focus();
        boolean selecting = s.selecting();
        boolean blurred = s.blurred();
        var hover = switch (e) {
            case Pointer.Move(var at) -> Optional.of(at);
            case Pointer.Down(var at) -> Optional.of(at);
            case Pointer.Up(var at) -> Optional.of(at);
            case Pointer.Leave _ -> Optional.<Point>empty();
        };
        switch (e) {
            case Pointer.Down(var at) -> {
                var hit = FocusTree.at(measured, at);
                var field = hit.flatMap(FocusTree.Target::input);
                if (hit.isPresent() && field.isPresent()) {
                    var target = hit.get();
                    var edit = focus.filter(f -> f.id().equals(target.id())).flatMap(Focus::edit)
                            .orElseGet(() -> TextEdit.of(field.get().value()));
                    edit = edit.placeCaret(indexAt(target.box(), field.get(), edit, at, text), false);
                    focus = Optional.of(new Focus(target.id(), true, Optional.of(edit)));
                    selecting = true;
                    blurred = false;
                } else if (HitTest.pressableAt(measured, at).isEmpty()) {
                    focus = Optional.empty();
                    blurred = true;
                }
            }
            case Pointer.Move(var at) -> {
                if (selecting && focus.isPresent()) {
                    var f = focus.get();
                    var target = FocusTree.find(measured, f.id());
                    if (target.isPresent() && target.get().input().isPresent() && f.edit().isPresent()) {
                        var edit = f.edit().get();
                        int index = indexAt(target.get().box(), target.get().input().get(), edit, at, text);
                        focus = Optional.of(new Focus(f.id(), f.visible(), Optional.of(edit.placeCaret(index, true))));
                    }
                }
            }
            case Pointer.Up _, Pointer.Leave _ -> selecting = false;
        }
        return new State<>(press.state(), focus, selecting, s.shortcut(), blurred, s.scroll(), hover);
    }

    private static <M> int indexAt(LayoutBox<M> box, Node.Input<M> field, TextEdit edit, Point at, TextMeasurer text) {
        var spec = TextSpec.of(field.style()).singleLine();
        float x = at.x() - box.bounds().x() + scroll(box, field, edit, text);
        return text.indexAt(edit.text(), spec, x);
    }

    // ---- keys -------------------------------------------------------------------------------

    private static <M> State<M> key(State<M> s, Keystroke k, Measured<M> laidOut, Measured<M> measured,
                                    Platform platform, List<Effect<M>> out) {
        var state = new State<>(s.pointer(), s.focus(), s.selecting(),
                k.isShortcut() ? Optional.of(k.key()) : Optional.<KeyCode>empty(), s.blurred(), s.scroll(), s.hover());
        var target = state.focus().flatMap(f -> FocusTree.find(measured, f.id()));
        var edit = state.focus().flatMap(Focus::edit);
        var field = target.flatMap(FocusTree.Target::input);
        if (field.isPresent() && edit.isPresent()) {
            if (edit.get().composing()) {
                return state; // the input method owns the keys until it commits
            }
            var command = EditKeys.of(k, platform);
            if (command.isPresent()) {
                return apply(state, command.get(), edit.get(), field.get(), out);
            }
            if (k.key().printable() && !k.isShortcut()) {
                return state; // its text arrives as TextInput
            }
        }
        for (var binding : FocusTree.bindings(measured, target)) {
            if (binding.matches(k, platform)) {
                out.add(new Send<>(binding.message()));
                return state;
            }
        }
        var mods = k.modifiers();
        if (k.key() == KeyCode.TAB && (mods.isEmpty() || mods.equals(java.util.Set.of(Modifier.SHIFT)))) {
            return traverse(state, laidOut, measured, !k.has(Modifier.SHIFT));
        }
        if ((k.key() == KeyCode.ENTER || k.key() == KeyCode.SPACE) && mods.isEmpty() && target.isPresent()
                && HitTest.pressMessage(target.get().box()).isPresent()) {
            out.add(new Send<>(HitTest.pressMessage(target.get().box()).orElseThrow()));
            return state;
        }
        if (mods.isEmpty()) {
            return scrollKey(state, k.key(), target, laidOut, measured);
        }
        return state;
    }

    private static <M> State<M> apply(State<M> s, EditKeys.Command command, TextEdit edit, Node.Input<M> field,
                                      List<Effect<M>> out) {
        var next = switch (command) {
            case EditKeys.Move(var direction, var unit, var extend) -> edit.move(direction, unit, extend);
            case EditKeys.Delete(var direction, var unit) -> edit.delete(direction, unit);
            case EditKeys.SelectAll() -> edit.selectAll();
            case EditKeys.Copy() -> {
                if (edit.hasSelection()) {
                    out.add(new Copy<>(edit.selected()));
                }
                yield edit;
            }
            case EditKeys.Cut() -> {
                if (!edit.hasSelection()) {
                    yield edit;
                }
                out.add(new Copy<>(edit.selected()));
                yield edit.insert("");
            }
            case EditKeys.Paste() -> {
                out.add(new RequestPaste<>());
                yield edit;
            }
        };
        return withEdit(s, next, edit, field, out);
    }

    private static <M> State<M> traverse(State<M> s, Measured<M> laidOut, Measured<M> measured, boolean forward) {
        var all = FocusTree.focusables(measured);
        if (all.isEmpty()) {
            return s;
        }
        int at = -1;
        if (s.focus().isPresent()) {
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id().equals(s.focus().get().id())) {
                    at = i;
                    break;
                }
            }
        }
        int n = all.size();
        int to = forward ? (at + 1) % n : (at < 0 ? n - 1 : (at - 1 + n) % n);
        var target = all.get(to);
        var edit = target.input().map(in -> TextEdit.selectingAll(in.value()));
        var focused = new State<>(s.pointer(), Optional.of(new Focus(target.id(), true, edit)), false, s.shortcut(),
                false, s.scroll(), s.hover());
        return reveal(focused, target, laidOut);
    }

    // ---- text -------------------------------------------------------------------------------

    private static <M> State<M> edit(State<M> s, Measured<M> measured, List<Effect<M>> out,
                                     java.util.function.UnaryOperator<TextEdit> change) {
        var focus = s.focus();
        var edit = focus.flatMap(Focus::edit);
        var field = focus.flatMap(f -> FocusTree.find(measured, f.id())).flatMap(FocusTree.Target::input);
        if (edit.isEmpty() || field.isEmpty()) {
            return s;
        }
        return withEdit(s, change.apply(edit.get()), edit.get(), field.get(), out);
    }

    private static <M> State<M> withEdit(State<M> s, TextEdit next, TextEdit before, Node.Input<M> field,
                                         List<Effect<M>> out) {
        if (!next.text().equals(before.text())) {
            out.add(new Send<>(field.change(next.text())));
        }
        var f = s.focus().orElseThrow();
        return new State<>(s.pointer(), Optional.of(new Focus(f.id(), f.visible(), Optional.of(next))), s.selecting(),
                s.shortcut(), s.blurred(), s.scroll(), s.hover());
    }

    // ---- frames -----------------------------------------------------------------------------

    private static <M> State<M> refresh(State<M> s, Measured<M> laidOut, Measured<M> measured) {
        var focus = s.focus().flatMap(f -> FocusTree.find(measured, f.id()).filter(t -> FocusTree.focusable(t.box()))
                .map(t -> new Focus(f.id(), f.visible(), t.input().map(in ->
                        f.edit().map(e -> e.adopt(in.value())).orElseGet(() -> TextEdit.of(in.value()))))));
        if (focus.isEmpty() && !s.blurred()) {
            focus = FocusTree.focusables(measured).stream()
                    .filter(t -> t.input().map(Node.Input::autofocus).orElse(false)).findFirst()
                    .map(t -> new Focus(t.id(), true, Optional.of(TextEdit.of(t.input().orElseThrow().value()))));
        }
        // forget boxes that are gone; keep the rest inside their new range
        var boxes = Scrolling.boxes(laidOut);
        var scroll = new HashMap<NodeId, Scroll>();
        s.scroll().forEach((id, at) -> {
            var box = boxes.get(id);
            if (box != null) {
                scroll.put(id, new Scroll(Math.clamp(at.offset(), 0, Scrolling.maxOffset(box)), at.pinned()));
            }
        });
        return new State<>(s.pointer(), focus, s.selecting() && focus.isPresent(), s.shortcut(), s.blurred(), scroll,
                s.hover());
    }

    // ---- scrolling ----------------------------------------------------------------------------

    /** How far one ↑ or ↓ scrolls. */
    public static final float LINE = 40;

    /**
     * The tree as it stands on screen: {@code laidOut} with every scrolling box's content moved by its
     * offset. Paint this, and hit-test this.
     */
    public static <M> Measured<M> placed(State<M> state, Measured<M> laidOut) {
        var boxes = Scrolling.boxes(laidOut);
        if (boxes.isEmpty()) {
            return laidOut;
        }
        var offsets = new HashMap<NodeId, Float>();
        boxes.forEach((id, box) -> offsets.put(id, offset(state, id, box)));
        return Scrolling.apply(laidOut, offsets);
    }

    /** Where scrolling box {@code box} (laid out unscrolled) stands for {@code state}. */
    static float offset(State<?> state, NodeId id, LayoutBox<?> box) {
        float max = Scrolling.maxOffset(box);
        var at = state.scroll().get(id);
        boolean end = Scrolling.anchor(box).orElse(ScrollAnchor.START) == ScrollAnchor.END;
        if (at == null) {
            return end ? max : 0;
        }
        return end && at.pinned() ? max : Math.clamp(at.offset(), 0, max);
    }

    private static <M> State<M> scrollTo(State<M> s, NodeId id, LayoutBox<M> box, float to) {
        float max = Scrolling.maxOffset(box);
        float clamped = Math.clamp(to, 0, max);
        var scroll = new HashMap<>(s.scroll());
        scroll.put(id, new Scroll(clamped, clamped >= max - 0.5f));
        return s.withScroll(scroll);
    }

    private static <M> State<M> wheel(State<M> s, Point at, float dy, Measured<M> laidOut, Measured<M> measured) {
        if (dy == 0) {
            return s;
        }
        var boxes = Scrolling.boxes(laidOut);
        var hit = FocusTree.at(measured, at);
        if (hit.isEmpty()) {
            return s;
        }
        var steps = hit.get().id().steps();
        for (int depth = steps.size(); depth >= 0; depth--) {
            var id = new NodeId(steps.subList(0, depth));
            var box = boxes.get(id);
            if (box == null) {
                continue;
            }
            float from = offset(s, id, box);
            float to = Math.clamp(from + dy, 0, Scrolling.maxOffset(box));
            if (to != from) {
                return scrollTo(s, id, box, to);
            }
        }
        return s;
    }

    private static <M> State<M> scrollKey(State<M> s, KeyCode key, Optional<FocusTree.Target<M>> focused,
                                          Measured<M> laidOut, Measured<M> measured) {
        var boxes = Scrolling.boxes(laidOut);
        var id = focused.flatMap(t -> enclosing(t.id(), boxes))
                .or(() -> s.hover().flatMap(p -> FocusTree.at(measured, p)).flatMap(t -> enclosing(t.id(), boxes)))
                .or(() -> boxes.entrySet().stream().filter(e -> Scrolling.maxOffset(e.getValue()) > 0)
                        .map(java.util.Map.Entry::getKey).findFirst());
        if (id.isEmpty()) {
            return s;
        }
        var box = boxes.get(id.get());
        float from = offset(s, id.get(), box);
        float page = Math.max(LINE, box.bounds().height() - LINE);
        float to = switch (key) {
            case UP -> from - LINE;
            case DOWN -> from + LINE;
            case PAGE_UP -> from - page;
            case PAGE_DOWN -> from + page;
            case HOME -> 0;
            case END -> Float.POSITIVE_INFINITY;
            default -> from;
        };
        return to == from ? s : scrollTo(s, id.get(), box, to);
    }

    /** The innermost scrolling box at or above {@code id}. */
    private static <M> Optional<NodeId> enclosing(NodeId id, Map<NodeId, LayoutBox<M>> boxes) {
        var steps = id.steps();
        for (int depth = steps.size(); depth >= 0; depth--) {
            var candidate = new NodeId(steps.subList(0, depth));
            if (boxes.containsKey(candidate) && Scrolling.maxOffset(boxes.get(candidate)) > 0) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /** Scrolls the boxes around {@code target}, innermost first, until it is in view. */
    private static <M> State<M> reveal(State<M> s, FocusTree.Target<M> target, Measured<M> laidOut) {
        var boxes = Scrolling.boxes(laidOut);
        var steps = target.id().steps();
        var state = s;
        for (int depth = steps.size() - 1; depth >= 0; depth--) {
            var id = new NodeId(steps.subList(0, depth));
            var box = boxes.get(id);
            if (box == null || Scrolling.maxOffset(box) == 0) {
                continue;
            }
            var placed = placed(state, laidOut);
            var shown = FocusTree.find(placed, target.id()).orElseThrow().box().bounds();
            var view = FocusTree.find(placed, id).orElseThrow().box().bounds();
            float from = offset(state, id, box);
            float to = from;
            if (shown.y() < view.y()) {
                to = from - (view.y() - shown.y());
            } else if (shown.bottom() > view.bottom()) {
                to = from + Math.min(shown.bottom() - view.bottom(), shown.y() - view.y());
            }
            if (to != from) {
                state = scrollTo(state, id, box, to);
            }
        }
        return state;
    }

    // ---- what to draw -----------------------------------------------------------------------

    /**
     * What the painter draws over the tree for this state: the focus ring and the focused field's text,
     * caret, selection and composition.
     *
     * @param ring  the focus ring, around the focused node (for a field, around the nearest bordered box
     *              that holds it), when focus is visible
     * @param field the focused text input as it must be drawn
     * @param scrollbars the thumb of each scrolling box whose content overflows: a thin bar along its right
     *                   edge, as long as the visible share of the content
     */
    public record Overlay(Optional<Ring> ring, Optional<Field> field, List<Rect> scrollbars) {

        /** Nothing to draw. */
        public static final Overlay NONE = new Overlay(Optional.empty(), Optional.empty(), List.of());

        public Overlay {
            Objects.requireNonNull(ring, "ring");
            Objects.requireNonNull(field, "field");
            scrollbars = List.copyOf(scrollbars);
        }
    }

    /**
     * A focus ring.
     *
     * @param bounds the box it surrounds
     * @param radius that box's corner radius
     */
    public record Ring(Rect bounds, float radius) {
    }

    /**
     * The focused text input, drawn from its editing state instead of its node.
     *
     * @param box         the input's placed node (compare by identity)
     * @param shown       the text, with any composition in place
     * @param scroll      how far the text is shifted left so the caret stays visible
     * @param caret       the caret
     * @param selection   the selection, when there is one
     * @param composition the underline under composed text
     */
    public record Field(LayoutBox<?> box, String shown, float scroll, Rect caret, Optional<Rect> selection,
                        Optional<Rect> composition) {
    }

    /** The scrollbar thumb's width, and its gap to the box's right edge, in logical pixels. */
    public static final float SCROLLBAR = 6;

    /** What to draw over the tree for {@code state}; {@code laidOut} is the tree laid out unscrolled. Pure. */
    public static <M> Overlay overlay(State<M> state, Measured<M> laidOut, TextMeasurer text) {
        var measured = placed(state, laidOut);
        var bars = new ArrayList<Rect>();
        Scrolling.boxes(laidOut).forEach((id, box) -> {
            float max = Scrolling.maxOffset(box);
            var b = box.bounds();
            if (max > 0 && b.height() > 2 * SCROLLBAR) {
                float track = b.height() - 4;
                float length = Math.max(2 * SCROLLBAR, track * b.height() / (b.height() + max));
                float top = b.y() + 2 + (track - length) * offset(state, id, box) / max;
                bars.add(new Rect(b.right() - SCROLLBAR - 2, top, SCROLLBAR, length));
            }
        });
        var target = state.focus().flatMap(f -> FocusTree.find(measured, f.id()));
        if (target.isEmpty()) {
            return new Overlay(Optional.empty(), Optional.empty(), bars);
        }
        var focus = state.focus().get();
        Optional<Ring> ring = focus.visible() ? Optional.of(ring(target.get())) : Optional.empty();
        var field = target.get().input().flatMap(in -> focus.edit().map(e -> field(target.get().box(), in, e, text)));
        return new Overlay(ring, field, bars);
    }

    private static <M> Ring ring(FocusTree.Target<M> target) {
        var path = target.path();
        if (target.input().isPresent()) {
            for (int i = path.size() - 2; i >= 0; i--) {
                if (path.get(i).content() instanceof Node.Box<M> b && b.style().border().isPresent()) {
                    return new Ring(path.get(i).bounds(), (float) b.style().radius().orElse(0));
                }
            }
        }
        var box = target.box();
        float radius = box.content() instanceof Node.Box<M> b ? (float) b.style().radius().orElse(0) : 0;
        return new Ring(box.bounds(), radius);
    }

    private static <M> Field field(LayoutBox<M> box, Node.Input<M> in, TextEdit edit, TextMeasurer text) {
        var spec = TextSpec.of(in.style()).singleLine();
        var shown = edit.shown();
        var b = box.bounds();
        float scroll = scroll(box, in, edit, text);
        float caretX = text.caretX(shown, spec, edit.shownCaret());
        var caret = new Rect(b.x() + caretX - scroll, b.y(), CARET_WIDTH, b.height());
        Optional<Rect> selection = Optional.empty();
        if (edit.hasSelection() && !edit.composing()) {
            float from = text.caretX(shown, spec, edit.selectionStart()) - scroll;
            float to = text.caretX(shown, spec, edit.selectionEnd()) - scroll;
            float left = Math.max(0, from);
            float right = Math.min(b.width(), to);
            if (right > left) {
                selection = Optional.of(new Rect(b.x() + left, b.y(), right - left, b.height()));
            }
        }
        var composition = edit.composition().map(c -> {
            float from = text.caretX(shown, spec, c.start()) - scroll;
            float to = text.caretX(shown, spec, c.start() + c.text().length()) - scroll;
            return new Rect(b.x() + Math.max(0, from), b.bottom() - 1, Math.max(0, Math.min(b.width(), to) - from), 1);
        });
        return new Field(box, shown, scroll, caret, selection, composition);
    }

    /** How far to shift the text left so the caret is inside the field. */
    private static <M> float scroll(LayoutBox<M> box, Node.Input<M> in, TextEdit edit, TextMeasurer text) {
        var spec = TextSpec.of(in.style()).singleLine();
        float caretX = text.caretX(edit.shown(), spec, edit.shownCaret());
        return Math.max(0, caretX + CARET_WIDTH - box.bounds().width());
    }
}
