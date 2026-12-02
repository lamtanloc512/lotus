package lotus.core;

import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;
import lotus.api.Key;

/**
 * Where a node sits in the tree, stable across frames: from the root down, each step is the child's
 * {@link Key} if it is keyed, else its index among its siblings. Focus follows a node by this id, so a
 * focused node keeps focus while the program re-renders, and children built from collections (always
 * keyed) keep it when they move. Value type.
 *
 * @param steps {@link Key} or {@link Integer} per level below the root
 */
public record NodeId(List<Object> steps) {

    /** The root. */
    public static final NodeId ROOT = new NodeId(List.of());

    public NodeId {
        steps = List.copyOf(steps);
        for (var s : steps) {
            if (!(s instanceof Key) && !(s instanceof Integer)) {
                throw new IllegalArgumentException("a step is a Key or an Integer index, got " + s);
            }
        }
    }

    /** This id one level down, at {@code step}. */
    NodeId child(Object step) {
        var more = new java.util.ArrayList<>(steps);
        more.add(Objects.requireNonNull(step, "step"));
        return new NodeId(more);
    }

    /** Written like {@code /0/key:a/2}. */
    @Override
    public String toString() {
        if (steps.isEmpty()) {
            return "/";
        }
        var out = new StringJoiner("/", "/", "");
        for (var s : steps) {
            out.add(s instanceof Key k ? "key:" + k.value() : s.toString());
        }
        return out.toString();
    }
}
