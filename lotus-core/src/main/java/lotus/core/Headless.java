package lotus.core;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Node;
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
 * next frame, exactly as handlers run between frames in a windowed host. A click goes through the same
 * {@link Pointer} machine as a real mouse.
 *
 * <p>Commands run synchronously on the calling thread ({@link Loop#inline}), so scripts are deterministic.
 * A command that throws produces a {@link Result.Err} carrying the exception's message.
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
    private Pointer.State<M> pointer = Pointer.initial();

    private Headless(Program<S, M> program, Size viewport, TextMeasurer text) {
        this.loop = Loop.inline(program, viewport, text);
    }

    /** Starts {@code program} in {@code viewport} with the {@link TextMeasurer#monospace()} measurer. */
    public static <S, M> Headless<S, M> start(Program<S, M> program, Size viewport) {
        return new Headless<>(program, viewport, TextMeasurer.monospace());
    }

    /** Starts {@code program} in {@code viewport}, measuring text with {@code text}. */
    public static <S, M> Headless<S, M> start(Program<S, M> program, Size viewport, TextMeasurer text) {
        return new Headless<>(program, viewport, text);
    }

    /** The current state. */
    public S state() {
        return loop.state();
    }

    /** The current placed tree. */
    public Measured<M> measured() {
        return loop.measured();
    }

    /** The current tree as text; see {@link TreeDump}. */
    public String dump() {
        return TreeDump.of(loop.measured());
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
        feed(new Pointer.Move(at));
        feed(new Pointer.Down(at));
        feed(new Pointer.Up(at));
        return this;
    }

    /**
     * Presses the centre of the first pressable node (in tree order) that contains a text equal to
     * {@code label}, as a user would.
     *
     * @throws NoSuchElementException if no pressable node shows {@code label}, or another node covers it
     */
    public Headless<S, M> press(String label) {
        Objects.requireNonNull(label, "label");
        var measured = loop.measured();
        var target = findPressable(measured.root(), label).orElseThrow(() ->
                new NoSuchElementException("no pressable node shows \"" + label + "\"\n" + dump()));
        var center = target.bounds().center();
        var hit = HitTest.pressableAt(measured, center);
        if (hit.isEmpty() || hit.get() != target) {
            throw new NoSuchElementException("\"" + label + "\" is covered at " + center + "\n" + dump());
        }
        return click(center.x(), center.y());
    }

    /** Lays the tree out again in {@code size}. */
    public Headless<S, M> resize(Size size) {
        loop.resize(size);
        return this;
    }

    /** Runs one frame; see the class description. */
    public Headless<S, M> frame() {
        loop.frame();
        return this;
    }

    /**
     * Runs frames until no message is waiting.
     *
     * @throws IllegalStateException if messages are still waiting after {@link #MAX_SETTLE_FRAMES} frames
     */
    public Headless<S, M> settle() {
        for (int i = 0; i < MAX_SETTLE_FRAMES && loop.pending() > 0; i++) {
            loop.frame();
        }
        if (loop.pending() > 0) {
            throw new IllegalStateException("still " + loop.pending() + " messages after " + MAX_SETTLE_FRAMES
                    + " frames; a command probably answers itself forever. Next: " + loop.peek().orElse(null));
        }
        return this;
    }

    private void feed(Pointer.Event event) {
        var step = Pointer.step(pointer, event, loop.measured());
        pointer = step.state();
        for (var effect : step.effects()) {
            if (effect instanceof Pointer.Send<M>(var message)) {
                loop.send(message);
            }
        }
    }

    private static <M> Optional<LayoutBox<M>> findPressable(LayoutBox<M> box, String label) {
        if (HitTest.pressMessage(box).isPresent() && showsText(box, label)) {
            return Optional.of(box);
        }
        for (var child : box.children()) {
            var found = findPressable(child, label);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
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
