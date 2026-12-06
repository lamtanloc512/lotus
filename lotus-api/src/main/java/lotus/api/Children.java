package lotus.api;

import java.util.AbstractList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * A box's children once checked: immutable, no nulls, no two keyed children with one key. A box made again with the
 * same children (a style changed, a handler added) takes this list as it is, so a long list is copied and checked
 * once, not once per call that styles its box.
 *
 * @param <M> the message type
 */
final class Children<M> extends AbstractList<Node<M>> implements RandomAccess {

    private final Object[] nodes;

    private Children(Object[] nodes) {
        this.nodes = nodes;
    }

    /**
     * {@code children} checked, or as they are when already checked.
     *
     * @throws IllegalArgumentException if two keyed children share a key
     */
    static <M> List<Node<M>> of(List<Node<M>> children) {
        if (children instanceof Children<M> checked) {
            return checked;
        }
        var nodes = children.toArray();
        HashSet<Key> seen = null;
        for (var node : nodes) {
            Objects.requireNonNull(node, "child");
            if (node instanceof Node.Keyed<?>(var key, var _)) {
                if (seen == null) {
                    seen = new HashSet<>();
                }
                if (!seen.add(key)) {
                    throw new IllegalArgumentException("duplicate key among siblings: " + key.value());
                }
            }
        }
        return new Children<>(nodes);
    }

    @Override
    @SuppressWarnings("unchecked") // only nodes of M are ever put in
    public Node<M> get(int index) {
        return (Node<M>) nodes[index];
    }

    @Override
    public int size() {
        return nodes.length;
    }
}
