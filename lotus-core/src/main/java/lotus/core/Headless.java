package lotus.core;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Fault;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;

/**
 * Runs a {@link Program} without a window: the same {@link Loop} a real host runs, driven by a script.
 * Agents and tests use it to click, type and read the tree.
 *
 * <p>The loop, one {@link #frame()} at a time:
 * <ol>
 *   <li>apply every message queued before the frame began, in order, through {@code update};</li>
 *   <li>run the commands those updates returned; their messages queue for the next frame;</li>
 *   <li>render and lay out the new state.</li>
 * </ol>
 * A frame with no queued message does nothing: an idle host does no work.
 * Input ({@link #click}, {@link #press}, {@link #send}) only queues messages: nothing changes until the
 * next frame, exactly as handlers run between frames in a windowed host. Clicks, keys and typing go
 * through the same {@link Interaction} machine as a real window, with the platform's editing shortcuts
 * ({@code mod} is Command on macOS): {@code app.press("Search").key("tab").type("hello").key("enter")}.
 * The clipboard is a string held by the host. Time is virtual: it stands still until {@link #advance}
 * or {@link #idle}, so animation is deterministic; the dump shows the tree where it is now.
 *
 * <p>Commands run synchronously on the calling thread ({@link Loop#inline}), so scripts are deterministic.
 * A command that throws produces a {@link Result.Err} carrying the exception's message.
 *
 * <p>Faults ({@link Fault}: an {@code update}, view, layout, input step or command that throws) are survived as
 * a window survives them: the state before stays, the last good tree stays. By default the host then throws them
 * at the test, so a bug fails it; {@link #lenient()} keeps them in {@link #faults()} instead and tells the
 * program as a window does, once per {@link FaultLog} on the virtual clock.
 *
 * <p>Engine (OOP): owns mutable state. Not thread-safe; use it from one thread.
 *
 * @param <S> the state type
 * @param <M> the message type
 */
public final class Headless<S, M> {

    /** The most frames {@link #settle()} runs before deciding commands loop forever. */
    public static final int MAX_SETTLE_FRAMES = 1_000;

    private final Loop<S, M> loop;
    private final TextMeasurer text;
    private final Platform platform;
    private Interaction.State<M> input;
    private String clipboard = "";
    private List<java.nio.file.Path> clipboardFiles = List.of();
    private lotus.api.Cursor cursor = lotus.api.Cursor.ARROW;
    private boolean pointerHidden;
    private boolean lenient;
    private FaultLog faultLog = FaultLog.EMPTY;
    private final java.util.List<Fault> faults = new java.util.ArrayList<>();
    private Interaction.Overlay lastOverlay;
    private AccessTree access = AccessTree.EMPTY;

    private Headless(Program<S, M> program, Size viewport, TextMeasurer text, Platform platform,
                     boolean reduceMotion) {
        this.input = Interaction.initial(reduceMotion);
        this.loop = Loop.inline(program, viewport, text);
        this.text = text;
        this.platform = Objects.requireNonNull(platform, "platform");
        feed(new Interaction.Refresh());
        takeFaults();
    }

    /**
     * Survives faults instead of throwing them: they are kept in {@link #faults()} and told to the program as a
     * window tells them. Faults already waiting are taken this way too.
     */
    public Headless<S, M> lenient() {
        lenient = true;
        takeFaults();
        return this;
    }

    /** The faults survived so far, oldest first (only kept when {@link #lenient()}). */
    public java.util.List<Fault> faults() {
        return java.util.List.copyOf(faults);
    }

    /** Takes the loop's faults: kept and told when lenient, else thrown. */
    private void takeFaults() {
        for (var fault : loop.faults()) {
            if (!lenient) {
                throw new IllegalStateException(fault.summary() + "\n" + fault.trace());
            }
            survived(fault);
        }
    }

    private void survived(Fault fault) {
        faults.add(fault);
        var noted = faultLog.note(fault, input.now());
        faultLog = noted.log();
        if (noted.tell()) {
            loop.tell(fault);
        }
    }

    /** Starts {@code program} in {@code viewport} with the {@link TextMeasurer#monospace()} measurer. */
    public static <S, M> Headless<S, M> start(Program<S, M> program, Size viewport) {
        return new Headless<>(program, viewport, TextMeasurer.monospace(), Platform.current(), false);
    }

    /** Starts {@code program} in {@code viewport}, measuring text with {@code text}. */
    public static <S, M> Headless<S, M> start(Program<S, M> program, Size viewport, TextMeasurer text) {
        return new Headless<>(program, viewport, text, Platform.current(), false);
    }

    /** Starts {@code program} with {@code platform}'s keyboard conventions, so a test means the same everywhere. */
    public static <S, M> Headless<S, M> start(Program<S, M> program, Size viewport, TextMeasurer text,
                                              Platform platform) {
        return new Headless<>(program, viewport, text, platform, false);
    }

    /** Like {@link #start(Program, Size, TextMeasurer, Platform)}; with {@code reduceMotion} nothing animates. */
    public static <S, M> Headless<S, M> start(Program<S, M> program, Size viewport, TextMeasurer text,
                                              Platform platform, boolean reduceMotion) {
        return new Headless<>(program, viewport, text, platform, reduceMotion);
    }

    /** The current state. */
    public S state() {
        return loop.state();
    }

    /**
     * The tree as it stands on screen, every box at its place: laid out, then copied with each scrolling box's content
     * moved by its offset ({@link Scrolling#copy}). Click coordinates refer to this.
     */
    public Measured<M> measured() {
        return Scrolling.copy(Interaction.placed(input, loop.measured()));
    }

    /**
     * The tree on screen as text (see {@link TreeDump}), then a line per scrolling box that overflows, such as
     * {@code scroll /1/2 120/840} (offset / how far it can go), then, if something is focused, a line such
     * as {@code focus /1/0 input "hel|lo"} where {@code |} is the caret and {@code [..]} the selection. A box drawn
     * other than as it is now (fading, entering, turning, pulsing, shimmering) adds a line such as
     * {@code layer /1/0 opacity=0.42 offset=0,3.5 turn=120}, and a box leaving one such as
     * {@code ghost /1/2 opacity=0.3}, so tests read motion at a moment of the virtual clock. Each text in the selection
     * of rendered text adds a line such as {@code selected /1/0/3 2..7 "llo w"}: the characters selected.
     */
    public String dump() {
        var out = new StringBuilder(TreeDump.of(measured()));
        Scrolling.boxes(loop.measured()).forEach((id, box) -> {
            float max = Scrolling.maxOffset(box);
            if (max > 0) {
                out.append("scroll ").append(id).append(' ').append(TreeDump.num(Interaction.offset(input, id, box)))
                        .append('/').append(TreeDump.num(max)).append('\n');
            }
        });
        out.append(Stage.describe(overlay(), input.motion().stage()));
        input.textSelection().ifPresent(selection -> {
            for (var part : TextSelections.parts(TextSelections.pieces(measured()), selection)) {
                out.append("selected ").append(part.piece().id()).append(' ').append(part.from()).append("..")
                        .append(part.to()).append(" \"")
                        .append(part.piece().content(), part.from(), part.to()).append("\"\n");
            }
        });
        input.focus().ifPresent(f -> {
            out.append("focus ").append(f.id());
            FocusTree.find(loop.measured(), f.id()).ifPresent(t -> out.append(' ').append(
                    t.input().isPresent() ? "input" : t.editor().isPresent() ? "editor" : "pressable"));
            f.edit().ifPresent(e -> out.append(" \"").append(marked(e)).append('"'));
            var area = input.areas().get(f.id());
            if (area != null) { // an editor: where the caret is, and its line
                var e = area.edit();
                var p = Editors.position(e);
                var lines = Lines.of(e.text());
                int line = lines.lineOf(e.caret());
                var marked = marked(new TextEdit(lines.line(line), Math.clamp(e.anchor() - lines.start(line), 0,
                        lines.line(line).length()), e.caret() - lines.start(line), java.util.Optional.empty()));
                out.append(" ").append(p.line()).append(":").append(p.column());
                if (p.selected() > 0) {
                    out.append(" selected=").append(p.selected());
                }
                out.append(" \"").append(marked).append('"');
            }
            out.append('\n');
        });
        return out.toString();
    }

    /** The focused node's id, if something has focus. */
    public Optional<NodeId> focused() {
        return input.focus().map(Interaction.Focus::id);
    }

    /** The focused text input's editing state, if a text input has focus. */
    public Optional<TextEdit> editing() {
        return input.focus().flatMap(Interaction.Focus::edit);
    }

    /**
     * The text the selection of rendered text holds, as Copy would put it on the clipboard; empty when nothing is
     * selected.
     */
    public String selectedText() {
        return input.textSelection().map(selection -> TextSelections.copied(
                TextSelections.parts(TextSelections.pieces(measured()), selection))).orElse("");
    }

    /** What the program last copied. */
    public String clipboard() {
        return clipboard;
    }

    /** Puts {@code files} on the clipboard beside its text, as if copied in the file manager or a screenshot. */
    public Headless<S, M> clipboardFiles(List<java.nio.file.Path> files) {
        clipboardFiles = List.copyOf(files);
        return this;
    }

    /** Puts {@code text} on the clipboard, as if copied from another app. */
    public Headless<S, M> clipboard(String text) {
        clipboardFiles = List.of();
        clipboard = Objects.requireNonNull(text, "text");
        return this;
    }

    /**
     * Presses {@code keystroke}, written like {@code tab}, {@code shift-tab}, {@code mod-a} or
     * {@code enter}, with this host's platform reading {@code mod}.
     */
    public Headless<S, M> key(String keystroke) {
        return key(Keystroke.parse(keystroke, platform));
    }

    /** Presses {@code keystroke}. */
    public Headless<S, M> key(Keystroke keystroke) {
        feed(new Interaction.KeyDown(keystroke));
        return this;
    }

    /** The strokes of a binding of several that wait for the rest of their keys, empty when none does. */
    public java.util.List<Keystroke> chord() {
        return input.chord();
    }

    /** Types {@code text} into the focused field, as the system's text input would deliver it. */
    public Headless<S, M> type(String typed) {
        feed(Interaction.TextInput.of(typed));
        return this;
    }

    /** Shows {@code composing} as an input method's uncommitted text; empty cancels it. */
    public Headless<S, M> compose(String composing) {
        feed(new Interaction.Compose(composing, composing.length(), -1, -1));
        return this;
    }

    /** The frame as a window would draw it now: the placed tree, focus ring, caret, selection, transitions. */
    public Interaction.Overlay overlay() {
        try {
            lastOverlay = Interaction.overlay(input, loop.measured(), text, platform);
        } catch (RuntimeException | Error e) {
            if (!lenient || lastOverlay == null) {
                throw e;
            }
            survived(Fault.of(Fault.Phase.DRAW, "overlay", e));
        }
        return lastOverlay;
    }

    /**
     * What a screen reader is told now: the {@link AccessTree} of the placed frame, the focus, the last
     * announcement and the text boxes' text ({@link Interaction#texts}), keeping the ids and the equal nodes of the
     * tree this returned last.
     */
    public AccessTree access() {
        access = AccessTree.of(Interaction.placed(input, loop.measured()), input.focus().map(Interaction.Focus::id),
                loop.announcement(), Interaction.texts(input, text), access);
        return access;
    }

    /**
     * A screen reader asks node {@code id} of {@link #access()} for {@code action}.
     *
     * @throws NoSuchElementException if the tree has no node {@code id}
     */
    public Headless<S, M> read(AccessAction action, long id) {
        return read(action, id, Interaction.Read.NONE);
    }

    /**
     * A screen reader asks node {@code id} of {@link #access()} for {@code action} with {@code data} (a selection, a
     * text to put in).
     *
     * @throws NoSuchElementException if the tree has no node {@code id}
     */
    public Headless<S, M> read(AccessAction action, long id, Interaction.Read.Data data) {
        var node = access().node(id).orElseThrow(() -> new NoSuchElementException("no node " + id));
        feed(new Interaction.Read(action, node.path(), data));
        return this;
    }

    /** Moves the pointer to ({@code x}, {@code y}) without pressing: hover styles follow it. */
    public Headless<S, M> hover(float x, float y) {
        feed(new Interaction.PointerInput(new Pointer.Move(Point.of(x, y))));
        return this;
    }

    /** Whether the pointer is hidden, as a {@link Interaction.HidePointer} hides it, until it next moves. */
    public boolean pointerHidden() {
        return pointerHidden;
    }

    /** The pointer's shape as the last cursor effect set it: what a window would show now. */
    public lotus.api.Cursor cursor() {
        return cursor;
    }

    /**
     * Holds {@code modifiers} down (and only those) until {@link #release()}: clicks, moves and drags go on with
     * them held, as the keys on a keyboard would. The host learns of them at once, as a window does on a key event.
     */
    public Headless<S, M> hold(lotus.api.Modifier... modifiers) {
        var held = java.util.EnumSet.noneOf(lotus.api.Modifier.class);
        held.addAll(java.util.Arrays.asList(modifiers));
        feed(new Interaction.Held(held));
        return this;
    }

    /** Holds this host's command key (Command on macOS, Control elsewhere). */
    public Headless<S, M> holdCommand() {
        return hold(platform.command());
    }

    /** Lets go of every modifier key. */
    public Headless<S, M> release() {
        return hold();
    }

    /** The interaction machine's state: focus, scrolling, motion. */
    public Interaction.State<M> interaction() {
        return input;
    }

    /** The tree as laid out, before scrolling: what the program's view produced. */
    public Measured<M> laidOut() {
        return loop.measured();
    }

    /** The virtual clock, in seconds: it starts at 0 and moves only with {@link #advance}. */
    public double clock() {
        return input.now();
    }

    /**
     * Moves the virtual clock on by {@code time}: transitions, smooth scrolls, blinking and fading move to
     * where they would be, and delayed messages ({@link lotus.api.Cmd#after}) that come due are queued. Messages
     * still wait for {@link #frame()}.
     */
    public Headless<S, M> advance(java.time.Duration time) {
        if (time.isNegative()) {
            throw new IllegalArgumentException("time goes forward, got " + time);
        }
        loop.advance(time);
        feed(new Interaction.Tick(input.now() + time.toNanos() / 1e9));
        return this;
    }

    /** {@code true} while something moves by itself: a transition, a smooth scroll, a fading scrollbar. */
    public boolean moving() {
        return Interaction.moving(input, loop.measured(), platform);
    }

    /**
     * Advances the clock in 60 Hz steps until nothing moves.
     *
     * @throws IllegalStateException if something still moves after 10 seconds
     */
    public Headless<S, M> idle() {
        for (int i = 0; i < 600 && moving(); i++) {
            advance(java.time.Duration.ofNanos(1_000_000_000L / 60));
        }
        if (moving()) {
            throw new IllegalStateException("still moving after 10 s of virtual time");
        }
        return this;
    }

    /** Messages waiting for the next frame. */
    public int pending() {
        return loop.pending();
    }

    /** Queues {@code message} for the next frame. */
    public Headless<S, M> send(M message) {
        loop.send(message);
        return this;
    }

    /**
     * Presses and releases at ({@code x}, {@code y}); queues the message of whatever handles a press there,
     * if anything.
     */
    public Headless<S, M> click(float x, float y) {
        var at = Point.of(x, y);
        feed(new Interaction.PointerInput(new Pointer.Move(at)));
        feed(new Interaction.PointerInput(new Pointer.Down(at)));
        feed(new Interaction.PointerInput(new Pointer.Up(at)));
        return this;
    }

    /**
     * Clicks the centre of the first node (in tree order) whose text is {@code label}: whatever is on top there
     * gets the click, as for a user.
     *
     * @throws NoSuchElementException if no node shows {@code label}
     */
    public Headless<S, M> clickOn(String label) {
        var at = boundsOf(label).center();
        return click(at.x(), at.y());
    }

    /** Clicks twice at ({@code x}, {@code y}), quickly: a double click. */
    public Headless<S, M> doubleClick(float x, float y) {
        return click(x, y).click(x, y);
    }

    /** Presses the middle button at ({@code x}, {@code y}): queues the message of the node there that takes it. */
    public Headless<S, M> middleClick(float x, float y) {
        var at = Point.of(x, y);
        feed(new Interaction.PointerInput(new Pointer.Move(at)));
        feed(new Interaction.PointerInput(new Pointer.MiddleDown(at)));
        return this;
    }

    /** Clicks the secondary button at ({@code x}, {@code y}): queues the menu message of the node there. */
    public Headless<S, M> rightClick(float x, float y) {
        var at = Point.of(x, y);
        feed(new Interaction.PointerInput(new Pointer.Move(at)));
        feed(new Interaction.PointerInput(new Pointer.SecondaryDown(at)));
        return this;
    }

    /**
     * Right-clicks the centre of the first node (in tree order) whose text is {@code label}.
     *
     * @throws NoSuchElementException if no node shows {@code label}
     */
    public Headless<S, M> rightClick(String label) {
        var at = boundsOf(label).center();
        return rightClick(at.x(), at.y());
    }

    /**
     * Presses the middle button at the centre of the first node (in tree order) whose text is {@code label}.
     *
     * @throws NoSuchElementException if no node shows {@code label}
     */
    public Headless<S, M> middleClick(String label) {
        var at = boundsOf(label).center();
        return middleClick(at.x(), at.y());
    }

    /**
     * Double-clicks the centre of the first node (in tree order) whose text is {@code label}.
     *
     * @throws NoSuchElementException if no node shows {@code label}
     */
    public Headless<S, M> doubleClick(String label) {
        var at = boundsOf(label).center();
        return doubleClick(at.x(), at.y());
    }

    private Rect boundsOf(String label) {
        Objects.requireNonNull(label, "label");
        var found = new java.util.ArrayList<Rect>();
        find(measured().root(), label, found);
        if (found.isEmpty()) {
            throw new NoSuchElementException("no node shows \"" + label + "\"\n" + dump());
        }
        return found.getFirst();
    }

    private static void find(LayoutBox<?> box, String label, java.util.List<Rect> found) {
        if (box.content() instanceof lotus.api.Node.Text<?> t && t.content().equals(label)) {
            found.add(box.bounds());
        }
        for (var child : box.children()) {
            find(child, label, found);
        }
    }

    /**
     * Presses the centre of the first pressable node (in tree order) that contains a text equal to
     * {@code label}, as a user would.
     *
     * @throws NoSuchElementException if no pressable node shows {@code label}, or another node covers it
     */
    public Headless<S, M> press(String label) {
        Objects.requireNonNull(label, "label");
        var measured = measured();
        var target = findPressable(measured.root(), label).orElseThrow(() ->
                new NoSuchElementException("no pressable node shows \"" + label + "\"\n" + dump()));
        var center = target.bounds().center();
        var hit = HitTest.pressableAt(measured, center);
        if (hit.isEmpty() || hit.get() != target) {
            throw new NoSuchElementException("\"" + label + "\" is covered at " + center + "\n" + dump());
        }
        return click(center.x(), center.y());
    }

    /**
     * Scrolls the wheel by {@code dy} logical pixels over ({@code x}, {@code y}); positive scrolls toward the
     * end. Takes effect at once: scrolling does not wait for a frame, because it never runs {@code update}.
     */
    public Headless<S, M> scroll(float x, float y, float dy) {
        feed(new Interaction.Wheel(Point.of(x, y), 0, dy));
        return this;
    }

    /** Pinches the trackpad over ({@code x}, {@code y}): what is there should grow by {@code factor}. */
    public Headless<S, M> pinch(float x, float y, float factor) {
        feed(new Interaction.Pinch(Point.of(x, y), factor));
        return this;
    }

    /** Scrolls sideways by {@code dx} logical pixels over ({@code x}, {@code y}); positive scrolls toward the right. */
    public Headless<S, M> scrollSideways(float x, float y, float dx) {
        feed(new Interaction.Wheel(Point.of(x, y), dx, 0));
        return this;
    }

    /** Presses at ({@code x}, {@code y}), drags to ({@code toX}, {@code toY}) and releases: selects text. */
    public Headless<S, M> feedDrag(float x, float y, float toX, float toY) {
        feed(new Interaction.PointerInput(new Pointer.Move(Point.of(x, y))));
        feed(new Interaction.PointerInput(new Pointer.Down(Point.of(x, y))));
        feed(new Interaction.PointerInput(new Pointer.Move(Point.of(toX, toY))));
        feed(new Interaction.PointerInput(new Pointer.Up(Point.of(toX, toY))));
        return this;
    }

    /** Presses the primary button at ({@code x}, {@code y}) and keeps it down; {@link #hover} moves, {@link #up} releases. */
    public Headless<S, M> down(float x, float y) {
        feed(new Interaction.PointerInput(new Pointer.Move(Point.of(x, y))));
        feed(new Interaction.PointerInput(new Pointer.Down(Point.of(x, y))));
        return this;
    }

    /** Releases the primary button at ({@code x}, {@code y}). */
    public Headless<S, M> up(float x, float y) {
        feed(new Interaction.PointerInput(new Pointer.Up(Point.of(x, y))));
        return this;
    }

    /** Lays the tree out again in {@code size}. */
    public Headless<S, M> resize(Size size) {
        loop.resize(size);
        feed(new Interaction.Refresh());
        return this;
    }

    /** Runs one frame; see the class description. */
    public Headless<S, M> frame() {
        if (loop.frame()) {
            feed(new Interaction.Refresh());
        }
        takeFaults();
        return this;
    }

    /**
     * Runs frames until no message is waiting.
     *
     * @throws IllegalStateException if messages are still waiting after {@link #MAX_SETTLE_FRAMES} frames
     */
    public Headless<S, M> settle() {
        for (int i = 0; i < MAX_SETTLE_FRAMES && loop.pending() > 0; i++) {
            frame();
        }
        if (loop.pending() > 0) {
            throw new IllegalStateException("still " + loop.pending() + " messages after " + MAX_SETTLE_FRAMES
                    + " frames; a command probably answers itself forever. Next: " + loop.peek().orElse(null));
        }
        return this;
    }

    private void feed(Interaction.Event event) {
        if (event instanceof Interaction.PointerInput(Pointer.Move _)) {
            pointerHidden = false;
        }
        Interaction.Step<M> step;
        try {
            step = Interaction.step(input, event, loop.measured(), text, platform);
        } catch (RuntimeException | Error e) { // the machine's state before the event stays
            if (!lenient) {
                throw e;
            }
            survived(Fault.of(Fault.Phase.INPUT, Fault.nameOf(event), e));
            return;
        }
        input = step.state();
        for (var effect : step.effects()) {
            switch (effect) {
                case Interaction.Send<M>(var message) -> loop.send(message);
                case Interaction.Copy<M>(var copied) -> {
                    clipboard = copied;
                    clipboardFiles = List.of();
                }
                case Interaction.RequestPaste<M>(var files) -> feed(new Interaction.Paste(clipboard, files ? clipboardFiles : List.of()));
                case Interaction.SetCursor<M>(var shape) -> cursor = shape;
                case Interaction.HidePointer<M> _ -> pointerHidden = true;
                case Interaction.TextInputEnabled<M> _, Interaction.MoveWindow<M> _ -> {
                }
            }
        }
        if (loop.window(Interaction.windows(input))) {
            feed(new Interaction.Refresh());
        }
    }

    private static String marked(TextEdit e) {
        var shown = e.shown().toString();
        if (e.composing()) {
            var c = e.composition().orElseThrow();
            int end = c.start() + c.text().length();
            return shown.substring(0, c.start()) + "_" + shown.substring(c.start(), end) + "_" + shown.substring(end);
        }
        if (!e.hasSelection()) {
            return shown.substring(0, e.caret()) + "|" + shown.substring(e.caret());
        }
        int a = e.selectionStart();
        int b = e.selectionEnd();
        return shown.substring(0, a) + "[" + shown.substring(a, b) + "]" + shown.substring(b);
    }

    /** The nearest pressable box around {@code label}: not a backdrop that holds it among much else. */
    private static <M> Optional<LayoutBox<M>> findPressable(LayoutBox<M> box, String label) {
        for (var child : box.children()) {
            var found = findPressable(child, label);
            if (found.isPresent()) {
                return found;
            }
        }
        return HitTest.pressable(box) && showsText(box, label) ? Optional.of(box) : Optional.empty();
    }

    private static boolean showsText(LayoutBox<?> box, String label) {
        if (box.content() instanceof Node.Text<?> t && t.content().equals(label)) {
            return true;
        }
        for (var child : box.children()) {
            if (showsText(child, label)) {
                return true;
            }
        }
        return false;
    }
}
