package lotus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.KeyCode;
import lotus.api.Keystroke;
import lotus.api.Modifier;
import lotus.api.Node;
import lotus.api.Platform;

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
     * @param <M>         the message type
     */
    public record State<M>(Pointer.State<M> pointer, Optional<Focus> focus, boolean selecting,
                           Optional<KeyCode> shortcut, boolean blurred) {
        public State {
            Objects.requireNonNull(pointer, "pointer");
            Objects.requireNonNull(focus, "focus");
            Objects.requireNonNull(shortcut, "shortcut");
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

    /** Raw input, in logical pixels. */
    public sealed interface Event permits PointerInput, KeyDown, TextInput, Compose, Paste, Refresh {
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
        return new State<>(Pointer.initial(), Optional.empty(), false, Optional.empty(), false);
    }

    /**
     * Feeds {@code event} to the machine in {@code state}.
     *
     * @param measured the frame on screen
     * @param text     measures text, to map clicks to caret positions
     * @param platform whose editing shortcuts apply
     */
    public static <M> Step<M> step(State<M> state, Event event, Measured<M> measured, TextMeasurer text,
                                   Platform platform) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(measured, "measured");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(platform, "platform");
        var out = new ArrayList<Effect<M>>();
        var next = switch (event) {
            case PointerInput(var e) -> pointer(state, e, measured, text, out);
            case KeyDown(var k) -> key(state, k, measured, platform, out);
            case TextInput(var t, var start, var end) -> {
                var typed = new State<>(state.pointer(), state.focus(), state.selecting(), Optional.empty(),
                        state.blurred());
                boolean stray = state.shortcut().map(k -> k.token().equalsIgnoreCase(t)).orElse(false);
                yield stray ? typed : edit(typed, measured, out, e -> e.commit(t, start, end));
            }
            case Compose(var t, var cursor, var start, var end) -> edit(state, measured, out,
                    e -> e.compose(t, cursor, start, end));
            case Paste(var t) -> edit(state, measured, out, e -> e.insert(t));
            case Refresh() -> refresh(state, measured);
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
        return new State<>(press.state(), focus, selecting, s.shortcut(), blurred);
    }

    private static <M> int indexAt(LayoutBox<M> box, Node.Input<M> field, TextEdit edit, Point at, TextMeasurer text) {
        var spec = TextSpec.of(field.style()).singleLine();
        float x = at.x() - box.bounds().x() + scroll(box, field, edit, text);
        return text.indexAt(edit.text(), spec, x);
    }

    // ---- keys -------------------------------------------------------------------------------

    private static <M> State<M> key(State<M> s, Keystroke k, Measured<M> measured, Platform platform,
                                    List<Effect<M>> out) {
        var state = new State<>(s.pointer(), s.focus(), s.selecting(),
                k.isShortcut() ? Optional.of(k.key()) : Optional.<KeyCode>empty(), s.blurred());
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
            return traverse(state, measured, !k.has(Modifier.SHIFT));
        }
        if ((k.key() == KeyCode.ENTER || k.key() == KeyCode.SPACE) && mods.isEmpty() && target.isPresent()) {
            HitTest.pressMessage(target.get().box()).ifPresent(m -> out.add(new Send<>(m)));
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

    private static <M> State<M> traverse(State<M> s, Measured<M> measured, boolean forward) {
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
        return new State<>(s.pointer(), Optional.of(new Focus(target.id(), true, edit)), false, s.shortcut(),
                false);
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
                s.shortcut(), s.blurred());
    }

    // ---- frames -----------------------------------------------------------------------------

    private static <M> State<M> refresh(State<M> s, Measured<M> measured) {
        var focus = s.focus().flatMap(f -> FocusTree.find(measured, f.id()).filter(t -> FocusTree.focusable(t.box()))
                .map(t -> new Focus(f.id(), f.visible(), t.input().map(in ->
                        f.edit().map(e -> e.adopt(in.value())).orElseGet(() -> TextEdit.of(in.value()))))));
        if (focus.isEmpty() && !s.blurred()) {
            focus = FocusTree.focusables(measured).stream()
                    .filter(t -> t.input().map(Node.Input::autofocus).orElse(false)).findFirst()
                    .map(t -> new Focus(t.id(), true, Optional.of(TextEdit.of(t.input().orElseThrow().value()))));
        }
        return new State<>(s.pointer(), focus, s.selecting() && focus.isPresent(), s.shortcut(), s.blurred());
    }

    // ---- what to draw -----------------------------------------------------------------------

    /**
     * What the painter draws over the tree for this state: the focus ring and the focused field's text,
     * caret, selection and composition.
     *
     * @param ring  the focus ring, around the focused node (for a field, around the nearest bordered box
     *              that holds it), when focus is visible
     * @param field the focused text input as it must be drawn
     */
    public record Overlay(Optional<Ring> ring, Optional<Field> field) {

        /** Nothing to draw. */
        public static final Overlay NONE = new Overlay(Optional.empty(), Optional.empty());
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

    /** What to draw over {@code measured} for {@code state}. Pure. */
    public static <M> Overlay overlay(State<M> state, Measured<M> measured, TextMeasurer text) {
        if (state.focus().isEmpty()) {
            return Overlay.NONE;
        }
        var focus = state.focus().get();
        var target = FocusTree.find(measured, focus.id());
        if (target.isEmpty()) {
            return Overlay.NONE;
        }
        Optional<Ring> ring = focus.visible() ? Optional.of(ring(target.get())) : Optional.empty();
        var field = target.get().input().flatMap(in -> focus.edit().map(e -> field(target.get().box(), in, e, text)));
        return new Overlay(ring, field);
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
