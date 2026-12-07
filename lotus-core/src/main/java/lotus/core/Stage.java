package lotus.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Cycle;
import lotus.api.Drawing;
import lotus.api.Node;
import lotus.api.Offstage;
import lotus.api.Style;
import lotus.motion.Track;

/**
 * Boxes coming onto the screen and leaving it ({@link Style#enter}, {@link Style#exit}), and the motion that goes
 * on by itself ({@link Cycle}): the runtime's half of them, kept in {@link Interaction.Motion}.
 *
 * <p>Each box that says how it enters or leaves has a {@link Presence} while it is on screen: a progress from 0
 * (off stage) to 1 (at its place) on the {@link Offstage}'s spring. A box whose node is gone and that says how it
 * leaves becomes a {@link Ghost}: the box as it was last laid out, drawn with its progress heading to 0, until it
 * arrives; it is not in the tree, so it takes no room and no input. A ghost whose node comes back enters again
 * from where the ghost was.
 *
 * <p>Laws (see {@code StageLawsTest}): an entering box's opacity, offset and scale are always between their off-stage
 * and resting values and reach the resting values in finite time; with reduced motion every box is at rest, there
 * are no ghosts, and every cycle holds its resting value; {@link #turn}, {@link #pulse} and {@link #sweep} are
 * periodic in the clock.
 *
 * <p>Value type; the functions are pure.
 *
 * <p>A windowed column ({@link lotus.api.Style#windowed}) gives no box to a child far from its view, but the child
 * is still there: it neither leaves when its box goes nor enters when its box comes back.
 *
 * @param mounted the first frame has been seen: nothing enters on it
 * @param present the boxes on screen that enter or leave, by node
 * @param ghosts  the boxes leaving, oldest first
 * @param windows the windowed columns of the last frame
 */
public record Stage(boolean mounted, Map<NodeId, Presence> present, List<Ghost> ghosts, List<Windows.Placed> windows) {

    /** Before the first frame. */
    public static final Stage EMPTY = new Stage(false, Map.of(), List.of(), List.of());

    /** How close to its end a progress counts as arrived. */
    static final double SETTLED = 1e-3;

    public Stage {
        present = Map.copyOf(present);
        ghosts = List.copyOf(ghosts);
        windows = List.copyOf(windows);
    }

    /** Whether one of {@code windows} holds a child, without a box, that {@code id} is in or is. */
    private static boolean held(List<Windows.Placed> windows, NodeId id) {
        for (var w : windows) {
            var step = id.stepUnder(w.column());
            if (step != null && w.holds(step)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A box on screen that enters or leaves.
     *
     * @param progress from 0, off stage, to 1, at its place
     * @param box      the box as laid out (unscrolled) at the last frame: what a ghost draws
     * @param shift    how far scrolling moved it down on screen at the last frame
     */
    public record Presence(Track progress, LayoutBox<?> box, float shift) {
        public Presence {
            Objects.requireNonNull(progress, "progress");
            Objects.requireNonNull(box, "box");
        }
    }

    /**
     * A box whose node is gone, drawn while it leaves.
     *
     * @param id       where its node was
     * @param box      the box as last laid out
     * @param progress heading to 0
     * @param to       where it goes
     * @param shift    how far scrolling moved it down on screen when it left
     */
    public record Ghost(NodeId id, LayoutBox<?> box, Track progress, Offstage to, float shift) {
        public Ghost {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(box, "box");
            Objects.requireNonNull(progress, "progress");
            Objects.requireNonNull(to, "to");
        }
    }

    /**
     * How a box is drawn this frame beyond its style: the painter draws it and everything in it as one layer at
     * {@code opacity}, moved by ({@code dx}, {@code dy}), scaled by {@code scale} and turned clockwise by
     * {@code turn} degrees about its centre, with {@code shimmer}'s light over what it drew and {@code frame}, a
     * flipbook's drawing this frame, fitted in its bounds over what it drew.
     *
     * @param opacity 0 to 1
     * @param dx      logical pixels right
     * @param dy      logical pixels down
     * @param scale   a multiple of its size
     * @param turn    degrees clockwise, 0 to 360
     * @param shimmer the light sweeping across it, if it shimmers this frame
     * @param frame   the page a flipbook shows this frame, if it is one
     */
    public record Layer(float opacity, float dx, float dy, float scale, float turn, Optional<Sweep> shimmer,
                        Optional<Page> frame) {
        /** Drawn as it is. */
        public static final Layer NONE = new Layer(1, 0, 0, 1, 0, Optional.empty());

        public Layer {
            Objects.requireNonNull(shimmer, "shimmer");
            Objects.requireNonNull(frame, "frame");
        }

        /** A layer that shows no flipbook's drawing. */
        public Layer(float opacity, float dx, float dy, float scale, float turn, Optional<Sweep> shimmer) {
            this(opacity, dx, dy, scale, turn, shimmer, Optional.empty());
        }

        /** {@code true} if it draws the box as it is. */
        public boolean plain() {
            return equals(NONE);
        }
    }

    /**
     * A flipbook's page this frame.
     *
     * @param index   which of its frames, from 0
     * @param drawing that frame's drawing
     */
    public record Page(int index, Drawing drawing) {
        public Page {
            Objects.requireNonNull(drawing, "drawing");
        }
    }

    /**
     * A shimmer's band this frame.
     *
     * @param light the colour at its middle
     * @param band  its width, in logical pixels
     * @param at    where its middle is, in window coordinates
     */
    public record Sweep(Color light, float band, float at) {
        public Sweep {
            Objects.requireNonNull(light, "light");
        }
    }

    /**
     * A ghost as drawn this frame: its box and how.
     *
     * @param box   what to draw
     * @param layer how
     */
    public record Shade(LayoutBox<?> box, Layer layer) {
        public Shade {
            Objects.requireNonNull(box, "box");
            Objects.requireNonNull(layer, "layer");
        }
    }

    // ---- presence -------------------------------------------------------------------------------------

    /**
     * The stage after a frame: boxes new on screen start entering (none on the first frame, none with
     * {@code reduce}), boxes gone that say how they leave become ghosts, ghosts that arrived are forgotten.
     *
     * @param laidOut the tree as laid out
     * @param placed  the same tree with its scrolling ({@link Interaction#placed}), whose offsets say how far each
     *                box stands from its laid-out place
     */
    static <M> Stage sync(Stage before, double now, boolean reduce, Measured<M> laidOut, Measured<M> placed) {
        var present = new HashMap<NodeId, Presence>();
        var returning = new HashMap<NodeId, Ghost>();
        for (var g : before.ghosts()) {
            returning.put(g.id(), g);
        }
        var laidStaged = laidOut.index().staged();
        var offsets = placed.offsets();
        for (int i = 0; i < laidStaged.size(); i++) {
            var spot = laidStaged.get(i);
            var laid = spot.box();
            if (!(laid.content() instanceof Node.Box<?> b)) {
                continue;
            }
            var enter = b.style().enter();
            var exit = b.style().exit();
            var id = laidStaged.get(i).id();
            var old = before.present().get(id);
            Track progress;
            if (reduce || !before.mounted()) {
                progress = Track.at(1);
            } else if (old != null) {
                progress = old.progress();
            } else if (returning.containsKey(id)) {
                var spring = enter.orElseGet(exit::get).spring();
                progress = returning.get(id).progress().with(now, spring).retarget(now, 1);
            } else if (enter.isPresent() && !held(before.windows(), id)) {
                progress = new Track(0, 1, 0, now, enter.get().spring());
            } else {
                progress = Track.at(1);
            }
            present.put(id, new Presence(progress, laid, -offsets.shift(spot.path(), spot.path().size() - 1)[1]));
        }
        var ghosts = new ArrayList<Ghost>();
        if (!reduce) {
            for (var g : before.ghosts()) {
                if (!present.containsKey(g.id()) && !g.progress().settled(now, SETTLED)) {
                    ghosts.add(g);
                }
            }
            var gone = new ArrayList<Ghost>();
            before.present().forEach((id, old) -> {
                if (present.containsKey(id) || !(old.box().content() instanceof Node.Box<?> b)
                        || held(laidOut.windows(), id)) {
                    return;
                }
                b.style().exit().ifPresent(to -> gone.add(new Ghost(id, old.box(),
                        old.progress().with(now, to.spring()).retarget(now, 0), to, old.shift())));
            });
            for (var g : gone) { // a box inside another that leaves goes with it, drawn once
                if (gone.stream().noneMatch(o -> o != g && inside(g.id(), o.id()))) {
                    ghosts.add(g);
                }
            }
        }
        return new Stage(true, present, ghosts, laidOut.windows());
    }

    /** {@code true} while something enters or leaves. */
    static boolean moving(Stage stage, double now) {
        for (var p : stage.present().values()) {
            if (!p.progress().settled(now, SETTLED)) {
                return true;
            }
        }
        for (var g : stage.ghosts()) {
            if (!g.progress().settled(now, SETTLED)) {
                return true;
            }
        }
        return false;
    }

    /** {@code progress} at {@code now}, kept between 0 and 1 so a spring's overshoot never passes either end. */
    static double progress(Track progress, double now) {
        return progress.settled(now, SETTLED) ? progress.to() : Math.clamp(progress.value(now), 0, 1);
    }

    /**
     * How a box looks {@code p} of the way from {@code away} (0) to its place (1), with {@code opacity} its own: the
     * opacity, offset and scale are each between their off-stage and resting values.
     */
    static Layer look(Offstage away, double p, float opacity) {
        return new Layer(opacity * mix(away.opacity(), 1, p), mix(away.dx(), 0, p), mix(away.dy(), 0, p),
                mix(away.scale(), 1, p), 0, Optional.empty());
    }

    private static float mix(float from, float to, double p) {
        return (float) (from + (to - from) * p);
    }

    /** {@code inner} is strictly inside {@code outer}. */
    private static boolean inside(NodeId inner, NodeId outer) {
        var a = inner.steps();
        var b = outer.steps();
        return a.size() > b.size() && a.subList(0, b.size()).equals(b);
    }

    // ---- cycles ---------------------------------------------------------------------------------------

    /** How far a spin has turned at {@code now}, in degrees from 0 to 360; 0 with {@code reduce}. */
    public static float turn(Cycle.Spin spin, double now, boolean reduce) {
        return reduce ? 0 : (float) (360 * phase(now, spin.period()));
    }

    /** A pulse's opacity at {@code now}: its high value at each period's start; its middle with {@code reduce}. */
    public static float pulse(Cycle.Pulse pulse, double now, boolean reduce) {
        if (reduce) {
            return pulse.middle();
        }
        double half = (pulse.high() - pulse.low()) / 2.0;
        return (float) Math.clamp(pulse.middle() + half * Math.cos(2 * Math.PI * phase(now, pulse.period())),
                pulse.low(), pulse.high());
    }

    /**
     * Where a shimmer's band is at {@code now} across {@code bounds}: its middle goes from one band left of the box to
     * one band right of it in each period, so it enters and leaves softly; none with {@code reduce}.
     */
    public static Optional<Sweep> sweep(Cycle.Shimmer shimmer, double now, boolean reduce, Rect bounds) {
        if (reduce) {
            return Optional.empty();
        }
        float travel = bounds.width() + 2 * shimmer.band();
        float from = bounds.x() - shimmer.band();
        float at = Math.clamp((float) (from + travel * phase(now, shimmer.period())), from, bounds.right() + shimmer.band());
        return Optional.of(new Sweep(shimmer.light(), shimmer.band(), at));
    }

    /**
     * Which of a flipbook's drawings shows at {@code now}: the {@code i}-th from {@code i * step} into each period
     * until the next; the first with {@code reduce}.
     */
    public static int frame(Cycle.Frames frames, double now, boolean reduce) {
        int n = frames.frames().size();
        return reduce ? 0 : (int) Math.floorMod((long) Math.floor(now / frames.step()), (long) n);
    }

    private static Page page(Cycle.Frames frames, double now, boolean reduce) {
        int index = frame(frames, now, reduce);
        return new Page(index, frames.frames().get(index));
    }

    /**
     * How often a cycle's picture changes, in seconds: a flipbook's {@linkplain Cycle.Frames#step step} (infinite
     * with one drawing, which never changes), 0 for the others, which change in every frame.
     */
    static double step(Cycle cycle) {
        return switch (cycle) {
            case Cycle.Frames f -> f.frames().size() > 1 ? f.step() : Double.POSITIVE_INFINITY;
            case Cycle.Spin _, Cycle.Pulse _, Cycle.Shimmer _ -> 0;
        };
    }

    /**
     * The first instant after {@code now} at which a picture that changes every {@code step} seconds changes: the
     * smallest double past {@code now} whose page ({@code floor(t / step)}) is not {@code now}'s. The page's start
     * {@code (k + 1) * step} is rounded, so it is moved up or down by single steps of the doubles until it is exact.
     */
    static double nextChange(double now, double step) {
        double k = Math.floor(now / step);
        double next = Math.max((k + 1) * step, Math.nextUp(now));
        for (int i = 0; i < 64 && Math.floor(next / step) <= k; i++) {
            next = Math.nextUp(next);
        }
        for (int i = 0; i < 64 && Math.nextDown(next) > now && Math.floor(Math.nextDown(next) / step) > k; i++) {
            next = Math.nextDown(next);
        }
        return next;
    }

    /** How far into its period the clock is, 0 (inclusive) to 1 (exclusive). */
    static double phase(double now, double period) {
        double cycles = now / period;
        double f = cycles - Math.floor(cycles);
        return f >= 1 ? 0 : f;
    }

    // ---- the frame ------------------------------------------------------------------------------------

    /** The opacity a box rests at by its style (and a transition's track), as {@link #layers} asks it. */
    @FunctionalInterface
    interface Base {
        float opacity(NodeId id, LayoutBox<?> box, Node.Box<?> node);
    }

    /**
     * How each box of {@code placed} is drawn this frame beyond its style, for the boxes drawn other than as they
     * are: faded, entering, turning, pulsing or shimmering.
     */
    static <M> Map<LayoutBox<?>, Layer> layers(Stage stage, double now, boolean reduce, Measured<M> placed, Base base) {
        var out = new IdentityHashMap<LayoutBox<?>, Layer>();
        for (var spot : placed.index().layered()) {
            var box = spot.box();
            if (!(box.content() instanceof Node.Box<?> b)) {
                continue;
            }
            var st = b.style();
            boolean stages = st.enter().isPresent() || st.exit().isPresent();
            var id = spot.id();
            float opacity = base.opacity(id, box, b);
            var layer = new Layer(opacity, 0, 0, 1, 0, Optional.empty());
            var p = stages ? stage.present().get(id) : null;
            if (p != null) {
                var away = st.enter().orElseGet(() -> st.exit().get());
                layer = look(away, progress(p.progress(), now), opacity);
            }
            if (st.cycle().isPresent()) {
                layer = switch (st.cycle().get()) {
                    case Cycle.Spin spin -> new Layer(layer.opacity(), layer.dx(), layer.dy(), layer.scale(),
                            turn(spin, now, reduce), Optional.empty());
                    case Cycle.Pulse pulse -> new Layer(layer.opacity() * pulse(pulse, now, reduce), layer.dx(),
                            layer.dy(), layer.scale(), 0, Optional.empty());
                    case Cycle.Shimmer shimmer -> new Layer(layer.opacity(), layer.dx(), layer.dy(), layer.scale(), 0,
                            sweep(shimmer, now, reduce, box.bounds()));
                    case Cycle.Frames frames -> new Layer(layer.opacity(), layer.dx(), layer.dy(), layer.scale(), 0,
                            Optional.empty(), Optional.of(page(frames, now, reduce)));
                };
            }
            if (!layer.plain()) {
                out.put(box, layer);
            }
        }
        return out;
    }

    /** {@code true} if a box's opacity is set, or may be while hovered or pressed. */
    static boolean fades(Style st) {
        return st.opacity().isPresent() || st.hover().map(h -> h.opacity().isPresent()).orElse(false)
                || st.active().map(a -> a.opacity().isPresent()).orElse(false);
    }

    /**
     * The ghosts as drawn this frame, by the box of {@code placed} they are drawn in: the nearest box around where
     * their node was that is still there (drawn after its children, so over their former siblings).
     */
    static <M> Map<LayoutBox<?>, List<Shade>> shades(Stage stage, double now, Measured<M> placed) {
        var out = new IdentityHashMap<LayoutBox<?>, List<Shade>>();
        var offsets = placed.offsets();
        for (var g : stage.ghosts()) {
            LayoutBox<?> host = placed.root();
            float tx = 0;
            float ty = 0;
            for (var step : g.id().steps().subList(0, g.id().steps().size() - 1)) {
                LayoutBox<?> next = null;
                for (int i = 0; i < host.children().size(); i++) {
                    if (Scrolling.step(host.children().get(i), i).equals(step)) {
                        next = host.children().get(i);
                        break;
                    }
                }
                if (next == null) {
                    break;
                }
                tx += offsets.x(host);
                ty += offsets.y(host);
                host = next;
            }
            tx += offsets.x(host);
            ty += offsets.y(host);
            float own = g.box().content() instanceof Node.Box<?> b ? (float) b.style().opacity().orElse(1) : 1;
            var look = look(g.to(), progress(g.progress(), now), own);
            var layer = new Layer(look.opacity(), look.dx() + tx, look.dy() + g.shift() + ty, look.scale(), 0,
                    Optional.empty());
            out.computeIfAbsent(host, _ -> new ArrayList<>()).add(new Shade(g.box(), layer));
        }
        return out;
    }

    /**
     * When the picture of a box that cycles next changes, while one is on screen (inside the window and every box
     * that clips it, not invisible, and not under an opaque box drawn after it): {@code now} if one of them changes
     * continuously (a spin, a pulse, a shimmer), else the next instant a flipbook turns its page; empty when none is
     * on screen or with {@code reduce}, when nothing cycles.
     */
    static <M> java.util.OptionalDouble nextCycle(Measured<M> placed, double now, boolean reduce) {
        if (reduce) {
            return java.util.OptionalDouble.empty();
        }
        var root = placed.root();
        var offsets = placed.offsets();
        double[] steps = placed.cycling(() -> {
            var found = new java.util.TreeSet<Double>();
            cycling(root, root, root.bounds(), offsets, 0, 0, found);
            found.remove(Double.POSITIVE_INFINITY);
            return found.stream().mapToDouble(Double::doubleValue).toArray();
        });
        if (steps.length == 0) {
            return java.util.OptionalDouble.empty();
        }
        if (steps[0] == 0) {
            return java.util.OptionalDouble.of(now);
        }
        double next = Double.POSITIVE_INFINITY;
        for (double step : steps) {
            next = Math.min(next, nextChange(now, step));
        }
        return java.util.OptionalDouble.of(next);
    }

    /** {@code box}'s bounds moved {@code dx} left and {@code dy} up: where it stands on screen. */
    private static Rect moved(LayoutBox<?> box, float dx, float dy) {
        var r = box.bounds();
        return dx == 0 && dy == 0 ? r : new Rect(r.x() - dx, r.y() - dy, r.width(), r.height());
    }

    /** Adds to {@code steps} the {@link #step} of each cycle on screen in {@code box}; stops at one that is 0. */
    private static boolean cycling(LayoutBox<?> root, LayoutBox<?> box, Rect clip, Offsets offsets, float dx, float dy,
                                   java.util.SortedSet<Double> steps) {
        Style st = box.content() instanceof Node.Box<?> b ? b.style() : null;
        if (st != null && st.opacity().orElse(1) <= 0) {
            return false;
        }
        var seen = intersect(moved(box, dx, dy), clip);
        if (st != null && st.cycle().isPresent() && seen.width() > 0 && seen.height() > 0
                && !covered(root, box, seen.center(), offsets)) {
            double step = step(st.cycle().get());
            steps.add(step);
            if (step == 0) {
                return true;
            }
        }
        var inner = st != null && (st.scrollY().isPresent() || st.scrollsX() || st.clip().orElse(false)) ? seen : clip;
        float ix = dx + offsets.x(box);
        float iy = dy + offsets.y(box);
        for (var child : box.children()) {
            if (cycling(root, child, inner, offsets, ix, iy, steps)) {
                return true;
            }
        }
        return false;
    }

    private static Rect intersect(Rect a, Rect b) {
        float x = Math.max(a.x(), b.x());
        float y = Math.max(a.y(), b.y());
        return new Rect(x, y, Math.max(0, Math.min(a.right(), b.right()) - x), Math.max(0, Math.min(a.bottom(), b.bottom()) - y));
    }

    /** Whether a box drawn after {@code target} (not inside it) with an opaque background covers {@code p}. */
    private static boolean covered(LayoutBox<?> root, LayoutBox<?> target, Point p, Offsets offsets) {
        return covered(root, target, p, new boolean[1], root.bounds(), offsets, 0, 0);
    }

    private static boolean covered(LayoutBox<?> box, LayoutBox<?> target, Point p, boolean[] after, Rect clip,
                                   Offsets offsets, float dx, float dy) {
        if (box == target) {
            after[0] = true;
            return false;
        }
        Style st = box.content() instanceof Node.Box<?> b ? b.style() : null;
        var at = moved(box, dx, dy);
        if (after[0] && st != null && clip.contains(p) && at.contains(p)
                && st.background().map(c -> c.argb() >>> 24 == 0xFF).orElse(false)) {
            return true;
        }
        var inner = st != null && (st.scrollY().isPresent() || st.scrollsX() || st.clip().orElse(false)) ? intersect(at, clip) : clip;
        float ix = dx + offsets.x(box);
        float iy = dy + offsets.y(box);
        for (var child : box.children()) {
            if (covered(child, target, p, after, inner, offsets, ix, iy)) {
                return true;
            }
        }
        return false;
    }

    /** Lines for {@link Headless#dump}: each box of {@code overlay} drawn other than as it is, then each ghost. */
    static String describe(Interaction.Overlay overlay, Stage stage) {
        var out = new StringBuilder();
        var root = overlay.placed().root();
        walk(root, root, new ArrayList<>(), (steps, box, _) -> {
            var layer = overlay.layers().get(box);
            if (layer != null) {
                out.append("layer ").append(new NodeId(steps)).append(describe(layer)).append('\n');
            }
        });
        var shades = new IdentityHashMap<LayoutBox<?>, Layer>();
        overlay.shades().values().forEach(list -> list.forEach(s -> shades.put(s.box(), s.layer())));
        for (var g : stage.ghosts()) {
            var layer = shades.get(g.box());
            if (layer != null) {
                out.append("ghost ").append(g.id()).append(describe(layer)).append('\n');
            }
        }
        return out.toString();
    }

    private static String describe(Layer layer) {
        var out = new StringBuilder();
        if (layer.opacity() != 1) {
            out.append(" opacity=").append(TreeDump.num(layer.opacity()));
        }
        if (layer.dx() != 0 || layer.dy() != 0) {
            out.append(" offset=").append(TreeDump.num(layer.dx())).append(',').append(TreeDump.num(layer.dy()));
        }
        if (layer.scale() != 1) {
            out.append(" scale=").append(TreeDump.num(layer.scale()));
        }
        if (layer.turn() != 0) {
            out.append(" turn=").append(TreeDump.num(layer.turn()));
        }
        layer.shimmer().ifPresent(s -> out.append(" shimmer=").append(TreeDump.num(s.at())));
        layer.frame().ifPresent(p -> out.append(" frame=").append(p.index()));
        return out.toString();
    }

    /** Visits each laid-out box with its placed twin and its path, in paint order; {@code steps} is reused. */
    private interface Visit {
        void at(List<Object> steps, LayoutBox<?> laid, LayoutBox<?> placed);
    }

    private static void walk(LayoutBox<?> laid, LayoutBox<?> placed, List<Object> steps, Visit f) {
        f.at(steps, laid, placed);
        var children = laid.children();
        var twins = placed.children();
        for (int i = 0; i < children.size() && i < twins.size(); i++) {
            steps.add(Scrolling.step(children.get(i), i));
            walk(children.get(i), twins.get(i), steps, f);
            steps.removeLast();
        }
    }
}
