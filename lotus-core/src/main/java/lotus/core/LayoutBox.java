package lotus.core;

import java.util.List;
import java.util.Objects;
import lotus.api.Node;

/**
 * A node placed on screen: the node, its rectangle and its placed children.
 *
 * <p>A {@link Node.Keyed} node is placed with the rectangle of the node it wraps; its children are that
 * node's children. {@link #content()} looks through the key.
 *
 * <p>Value type: immutable and thread-safe if its messages are.
 *
 * @param node     the node, as the view built it
 * @param bounds   where it sits, in window coordinates
 * @param children its placed children, in order
 * @param <M>      the message type
 */
public record LayoutBox<M>(Node<M> node, Rect bounds, List<LayoutBox<M>> children) {

    public LayoutBox {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(bounds, "bounds");
        children = List.copyOf(children);
    }

    /** The node with any key unwrapped. */
    public Node<M> content() {
        return node instanceof Node.Keyed<M>(var _, var inner) ? inner : node;
    }
}
