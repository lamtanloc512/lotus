package lotus.core;

import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;
import lotus.api.Key;

/**
 * Where a node sits in the tree, stable across frames: from the root down, each step is the child's
 * {@link Key} if it is keyed, else its index among its siblings. Focus follows a node by this id, so a
 * focused node keeps focus while the program re-renders, and children built from collections (always
 * keyed) keep it when they move. Value type: two ids are equal when their {@link #steps} are, and the hash
 * is that of the steps.
 *
 * <p>Held as a link to the parent's id with the last step, so {@link #child} is constant time and the hash is
 * kept: the runtime makes an id for every node it walks, every frame.
 */
public final class NodeId {

    /** The root. */
    public static final NodeId ROOT = new NodeId(null, null);

    private final NodeId parent; // null for a root
    private final Object step; // null for a root
    private final int depth;
    private final int hash;

    /**
     * The id at {@code steps} below the root.
     *
     * @param steps {@link Key} or {@link Integer} per level below the root
     * @throws IllegalArgumentException if a step is neither
     */
    public NodeId(List<Object> steps) {
        var at = ROOT;
        for (int i = 0; i < steps.size() - 1; i++) {
            at = at.child(steps.get(i));
        }
        if (steps.isEmpty()) {
            parent = null;
            step = null;
            depth = 0;
            hash = 1;
        } else {
            parent = at;
            step = checked(steps.getLast());
            depth = at.depth + 1;
            hash = 31 * at.hash + step.hashCode();
        }
    }

    private NodeId(NodeId parent, Object step) {
        this.parent = parent;
        this.step = step;
        this.depth = parent == null ? 0 : parent.depth + 1;
        this.hash = parent == null ? 1 : 31 * parent.hash + step.hashCode();
    }

    private static Object checked(Object step) {
        if (!(Objects.requireNonNull(step, "step") instanceof Key) && !(step instanceof Integer)) {
            throw new IllegalArgumentException("a step is a Key or an Integer index, got " + step);
        }
        return step;
    }

    /** This id one level down, at {@code step}. */
    NodeId child(Object step) {
        return new NodeId(this, checked(step));
    }

    /** The step under {@code ancestor} that leads to this id, or {@code null} when this id is not inside it. */
    Object stepUnder(NodeId ancestor) {
        if (depth <= ancestor.depth) {
            return null;
        }
        var at = this;
        while (at.depth > ancestor.depth + 1) {
            at = at.parent;
        }
        return at.parent.equals(ancestor) ? at.step : null;
    }

    /** {@link Key} or {@link Integer} per level below the root, from the root down. */
    public List<Object> steps() {
        var out = new Object[depth];
        for (var at = this; at.depth > 0; at = at.parent) {
            out[at.depth - 1] = at.step;
        }
        return List.of(out);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof NodeId other)) {
            return false;
        }
        var a = this;
        var b = other;
        while (a != b) {
            if (a.depth != b.depth || a.hash != b.hash || !Objects.equals(a.step, b.step)) {
                return false;
            }
            if (a.depth == 0) {
                return true;
            }
            a = a.parent;
            b = b.parent;
        }
        return true;
    }

    @Override
    public int hashCode() {
        return hash;
    }

    /** Written like {@code /0/key:a/2}. */
    @Override
    public String toString() {
        if (depth == 0) {
            return "/";
        }
        var out = new StringJoiner("/", "/", "");
        for (var s : steps()) {
            out.add(s instanceof Key k ? "key:" + k.value() : s.toString());
        }
        return out.toString();
    }
}
