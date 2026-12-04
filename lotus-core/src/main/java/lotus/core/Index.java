package lotus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Style;

/**
 * What the runtime looks for in a placed tree on every step and every frame, found in one walk: the nodes that take
 * focus, the boxes that ask to be revealed, the boxes whose look the runtime changes (hover, press, transitions,
 * entering, leaving, cycling, fading), the grids that are told their size and the first chord sink. Every later step
 * then visits only those boxes, so a step that changes nothing costs the same whatever the tree's size.
 *
 * <p>Value type: a pure function of its tree, built once per {@link Measured} when first asked
 * ({@link Measured#index}); each list is in tree order.
 *
 * @param <M> the message type
 */
final class Index<M> {

    /**
     * A box and its id.
     *
     * @param id  where it is in the tree
     * @param box the box
     * @param <M> the message type
     */
    record Spot<M>(NodeId id, LayoutBox<M> box) {
    }

    private final List<FocusTree.Target<M>> focusables;
    private final List<FocusTree.Target<M>> revealing;
    private final List<Spot<M>> styled;
    private final List<Spot<M>> staged;
    private final List<Spot<M>> layered;
    private final List<LayoutBox<M>> grids;
    private final Optional<Handler.OnChord<M>> chordSink;
    private final boolean cycles;
    private volatile Boolean cycling;

    private Index(Builder<M> b) {
        focusables = List.copyOf(b.focusables);
        revealing = List.copyOf(b.revealing);
        styled = List.copyOf(b.styled);
        staged = List.copyOf(b.staged);
        layered = List.copyOf(b.layered);
        grids = List.copyOf(b.grids);
        chordSink = Optional.ofNullable(b.chordSink);
        cycles = b.cycles;
    }

    /** The index of the tree under {@code root}, by one walk. */
    static <M> Index<M> of(LayoutBox<M> root) {
        var b = new Builder<M>();
        b.walk(root, NodeId.ROOT, FocusTree.Trail.of(root));
        return new Index<>(b);
    }

    /** Every focusable node ({@link FocusTree#focusable}), in Tab order. */
    List<FocusTree.Target<M>> focusables() {
        return focusables;
    }

    /** The boxes whose style asks to be scrolled into view when they appear. */
    List<FocusTree.Target<M>> revealing() {
        return revealing;
    }

    /** The boxes with a hover or pressed style, or a colour transition. */
    List<Spot<M>> styled() {
        return styled;
    }

    /** The boxes that enter or leave ({@link Style#enter}, {@link Style#exit}). */
    List<Spot<M>> staged() {
        return staged;
    }

    /** The boxes that may be drawn other than as their style says: entering, leaving, cycling or fading. */
    List<Spot<M>> layered() {
        return layered;
    }

    /** The terminal grids that ask to be told their size ({@code Grid.on().resize()}). */
    List<LayoutBox<M>> grids() {
        return grids;
    }

    /** The first box's chord handler, in tree order. */
    Optional<Handler.OnChord<M>> chordSink() {
        return chordSink;
    }

    /** Whether a box that cycles shows, by {@code visible} the first time it is asked; {@code false} with none. */
    boolean cycling(BooleanSupplier visible) {
        if (!cycles) {
            return false;
        }
        var known = cycling;
        if (known == null) {
            known = visible.getAsBoolean();
            cycling = known;
        }
        return known;
    }

    private static final class Builder<M> {
        final List<FocusTree.Target<M>> focusables = new ArrayList<>();
        final List<FocusTree.Target<M>> revealing = new ArrayList<>();
        final List<Spot<M>> styled = new ArrayList<>();
        final List<Spot<M>> staged = new ArrayList<>();
        final List<Spot<M>> layered = new ArrayList<>();
        final List<LayoutBox<M>> grids = new ArrayList<>();
        Handler.OnChord<M> chordSink;
        boolean cycles;

        void walk(LayoutBox<M> box, NodeId id, FocusTree.Trail<M> path) {
            if (FocusTree.focusable(box)) {
                focusables.add(new FocusTree.Target<>(id, path));
            }
            if (box.content() instanceof Node.Box<M> b) {
                look(id, box, b, path);
            } else if (box.content() instanceof Node.Grid<M> g && g.on().resize().isPresent()) {
                grids.add(box);
            }
            var children = box.children();
            for (int i = 0; i < children.size(); i++) {
                var child = children.get(i);
                walk(child, id.child(Scrolling.step(child, i)), path.then(child));
            }
        }

        private void look(NodeId id, LayoutBox<M> box, Node.Box<M> b, FocusTree.Trail<M> path) {
            var st = b.style();
            if (st.reveal().orElse(false)) {
                revealing.add(new FocusTree.Target<>(id, path));
            }
            if (st.transition().isPresent() || st.hover().isPresent() || st.active().isPresent()) {
                styled.add(new Spot<>(id, box));
            }
            boolean stages = st.enter().isPresent() || st.exit().isPresent();
            if (stages) {
                staged.add(new Spot<>(id, box));
            }
            if (stages || st.cycle().isPresent() || Stage.fades(st)) {
                layered.add(new Spot<>(id, box));
            }
            cycles |= st.cycle().isPresent();
            if (chordSink == null) {
                for (var h : b.handlers()) {
                    if (h instanceof Handler.OnChord<M> sink) {
                        chordSink = sink;
                        break;
                    }
                }
            }
        }
    }
}
