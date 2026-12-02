package lotus.core;

import java.util.ArrayDeque;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.Result;

/**
 * Runs a {@link Program} without a window: the same frame loop a real host runs, driven by a script.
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
 * next frame, exactly as handlers run between frames in a windowed host.
 *
 * <p>Commands run synchronously on the calling thread, so scripts are deterministic. A command that
 * throws produces a {@link Result.Err} carrying the exception's message.
 *
 * <p>Engine (OOP): owns mutable state. Not thread-safe; use it from one thread.
 *
 * @param <S> the state type
 * @param <M> the message type
 */
public final class Headless<S, M> {

    /** The most frames {@link #settle()} runs before deciding commands loop forever. */
    public static final int MAX_SETTLE_FRAMES = 1_000;

    private final Program<S, M> program;
    private final TextMeasurer text;
    private final ArrayDeque<M> queue = new ArrayDeque<>();
    private S state;
    private Size viewport;
    private Measured<M> measured;

    private Headless(Program<S, M> program, Size viewport, TextMeasurer text) {
        this.program = Objects.requireNonNull(program, "program");
        this.viewport = Objects.requireNonNull(viewport, "viewport");
        this.text = Objects.requireNonNull(text, "text");
        this.state = program.init();
        run(program.initCmd());
        relayout();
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
        return state;
    }

    /** The current placed tree. */
    public Measured<M> measured() {
        return measured;
    }

    /** The current tree as text; see {@link TreeDump}. */
    public String dump() {
        return TreeDump.of(measured);
    }

    /** Messages waiting for the next frame. */
    public int pending() {
        return queue.size();
    }

    /** Queues {@code message} for the next frame. */
    public Headless<S, M> send(M message) {
        queue.add(Objects.requireNonNull(message, "message"));
        return this;
    }

    /** Presses at ({@code x}, {@code y}); queues the message of whatever handles it there, if anything. */
    public Headless<S, M> click(float x, float y) {
        HitTest.pressAt(measured, Point.of(x, y)).ifPresent(queue::add);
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
        viewport = Objects.requireNonNull(size, "size");
        relayout();
        return this;
    }

    /** Runs one frame; see the class description. */
    public Headless<S, M> frame() {
        int n = queue.size();
        if (n == 0) {
            return this;
        }
        Cmd<M> work = Cmd.none();
        for (int i = 0; i < n; i++) {
            var next = program.step(state, queue.poll());
            state = next.state();
            work = work.combine(next.cmd());
        }
        run(work);
        relayout();
        return this;
    }

    /**
     * Runs frames until no message is waiting.
     *
     * @throws IllegalStateException if messages are still waiting after {@link #MAX_SETTLE_FRAMES} frames
     */
    public Headless<S, M> settle() {
        for (int i = 0; i < MAX_SETTLE_FRAMES && !queue.isEmpty(); i++) {
            frame();
        }
        if (!queue.isEmpty()) {
            throw new IllegalStateException("still " + queue.size() + " messages after " + MAX_SETTLE_FRAMES
                    + " frames; a command probably answers itself forever. Next: " + queue.peek());
        }
        return this;
    }

    private void run(Cmd<M> cmd) {
        for (var leaf : cmd.leaves()) {
            queue.add(perform(leaf));
        }
    }

    private <T> M perform(Cmd.Perform<T, M> p) {
        Result<T> outcome;
        try {
            outcome = Result.ok(p.work().call());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            outcome = Result.err("interrupted");
        } catch (Exception e) {
            outcome = Result.err(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
        return Objects.requireNonNull(p.toMessage().apply(outcome), "command produced a null message");
    }

    private void relayout() {
        measured = Layout.measure(program.render(state), viewport, text);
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
