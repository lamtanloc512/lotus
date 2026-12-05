package lotus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Handler;
import lotus.api.Node;

/**
 * The focusable nodes of a placed tree, in Tab order (tree order), each with its {@link NodeId} and the
 * path from the root down to it. Focusable: text inputs, editors, grids that hear keys and pressable boxes. Pure.
 */
public final class FocusTree {

    private FocusTree() {
    }

    /**
     * A placed node and where it is.
     *
     * @param id   its stable id
     * @param path the placed nodes from the root down to it
     * @param <M>  the message type
     */
    public record Target<M>(NodeId id, List<LayoutBox<M>> path) {
        public Target {
            Objects.requireNonNull(id, "id");
            path = path instanceof Trail<M> t ? t : List.copyOf(path);
            if (path.isEmpty()) {
                throw new IllegalArgumentException("a target's path holds at least the root");
            }
        }

        /** The node itself. */
        public LayoutBox<M> box() {
            return path.getLast();
        }

        /** The text input, if this is one. */
        public Optional<Node.Input<M>> input() {
            return box().content() instanceof Node.Input<M> in ? Optional.of(in) : Optional.empty();
        }

        /** The grid of cells, if this is one. */
        public Optional<Node.Grid<M>> grid() {
            return box().content() instanceof Node.Grid<M> g ? Optional.of(g) : Optional.empty();
        }

        /** The editor, if this is one. */
        public Optional<Node.Editor<M>> editor() {
            return box().content() instanceof Node.Editor<M> ed ? Optional.of(ed) : Optional.empty();
        }
    }

    /**
     * A path from the root shared with its parent's: one node more than its parent, so a walk that names every node's
     * path builds each in constant time. Value type: immutable; its array is made the first time an inner node is read.
     *
     * @param <M> the message type
     */
    static final class Trail<M> extends java.util.AbstractList<LayoutBox<M>> implements java.util.RandomAccess {

        private final Trail<M> parent;
        private final LayoutBox<M> last;
        private final int size;
        private volatile LayoutBox<M>[] all;

        private Trail(Trail<M> parent, LayoutBox<M> last) {
            this.parent = parent;
            this.last = Objects.requireNonNull(last, "last");
            this.size = parent == null ? 1 : parent.size + 1;
        }

        /** The path of the root alone. */
        static <M> Trail<M> of(LayoutBox<M> root) {
            return new Trail<>(null, root);
        }

        /** This path and then {@code child}. */
        Trail<M> then(LayoutBox<M> child) {
            return new Trail<>(this, child);
        }

        /** The path without its last node, or {@code null} for the root's. */
        Trail<M> parent() {
            return parent;
        }

        /** The last node. */
        LayoutBox<M> last() {
            return last;
        }

        @Override
        public LayoutBox<M> get(int i) {
            Objects.checkIndex(i, size);
            if (i == size - 1) {
                return last;
            }
            return array()[i];
        }

        @Override
        public int size() {
            return size;
        }

        @SuppressWarnings("unchecked")
        private LayoutBox<M>[] array() {
            var known = all;
            if (known == null) {
                known = (LayoutBox<M>[]) new LayoutBox<?>[size];
                var at = this;
                for (int i = size - 1; i >= 0; i--) {
                    known[i] = at.last;
                    at = at.parent;
                }
                all = known;
            }
            return known;
        }
    }

    /** {@code true} for nodes that take focus: text inputs, editors, grids that hear keys and pressable boxes. */
    public static boolean focusable(LayoutBox<?> box) {
        return box.content() instanceof Node.Input<?> || box.content() instanceof Node.Editor<?>
                || box.content() instanceof Node.Grid<?> g && g.on().focusable() || HitTest.pressable(box);
    }

    /** Every focusable node, in Tab order. */
    public static <M> List<Target<M>> focusables(Measured<M> measured) {
        return measured.index().focusables();
    }

    /** The boxes whose style asks to be scrolled into view when they appear ({@link lotus.api.Style#reveal}). */
    public static <M> List<Target<M>> revealing(Measured<M> measured) {
        return measured.index().revealing();
    }

    /** The node with {@code id}, if the tree still has it. */
    public static <M> Optional<Target<M>> find(Measured<M> measured, NodeId id) {
        var path = new ArrayList<LayoutBox<M>>();
        var box = measured.root();
        path.add(box);
        for (var step : id.steps()) {
            LayoutBox<M> next = null;
            var children = box.children();
            if (step instanceof Integer i) {
                if (i < children.size() && !(children.get(i).node() instanceof Node.Keyed<M>)) {
                    next = children.get(i);
                }
            } else {
                for (var c : children) {
                    if (c.node() instanceof Node.Keyed<M> k && k.key().equals(step)) {
                        next = c;
                        break;
                    }
                }
            }
            if (next == null) {
                return Optional.empty();
            }
            box = next;
            path.add(box);
        }
        return Optional.of(new Target<>(id, path));
    }

    /** The deepest node under {@code p}, with its id and path. */
    public static <M> Optional<Target<M>> at(Measured<M> measured, Point p) {
        var path = HitTest.path(measured, p);
        if (path.isEmpty()) {
            return Optional.empty();
        }
        var id = NodeId.ROOT;
        for (int i = 1; i < path.size(); i++) {
            id = id.child(step(path.get(i - 1), path.get(i)));
        }
        return Optional.of(new Target<>(id, path));
    }

    /** The key bindings that hear a key with focus on {@code target} (or nothing focused): deepest first. */
    static <M> List<Handler.OnKey<M>> bindings(Measured<M> measured, Optional<Target<M>> target) {
        var path = target.map(Target::path).orElse(List.of(measured.root()));
        var out = new ArrayList<Handler.OnKey<M>>();
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).content() instanceof Node.Box<M> b) {
                for (var h : b.handlers()) {
                    if (h instanceof Handler.OnKey<M> k) {
                        out.add(k);
                    }
                }
            }
        }
        return out;
    }

    /** The key bindings of each box with focus on {@code target} (or nothing focused), deepest box first; boxes with none are left out. */
    static <M> List<List<Handler.OnKey<M>>> keyGroups(Measured<M> measured, Optional<Target<M>> target) {
        var path = target.map(Target::path).orElse(List.of(measured.root()));
        var out = new ArrayList<List<Handler.OnKey<M>>>();
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).content() instanceof Node.Box<M> b) {
                var group = new ArrayList<Handler.OnKey<M>>();
                for (var h : b.handlers()) {
                    if (h instanceof Handler.OnKey<M> k) {
                        group.add(k);
                    }
                }
                if (!group.isEmpty()) {
                    out.add(List.copyOf(group));
                }
            }
        }
        return List.copyOf(out);
    }

    /** What the first box with an {@link Handler.OnChord} (in tree order) makes of the waiting strokes, if any box has one. */
    static <M> Optional<Handler.OnChord<M>> chordSink(Measured<M> measured) {
        return measured.index().chordSink();
    }

    private static Object step(LayoutBox<?> parent, LayoutBox<?> child) {
        if (child.node() instanceof Node.Keyed<?> k) {
            return k.key();
        }
        var siblings = parent.children();
        for (int i = 0; i < siblings.size(); i++) {
            if (siblings.get(i) == child) {
                return i;
            }
        }
        throw new IllegalStateException("child not found under its parent");
    }
}
