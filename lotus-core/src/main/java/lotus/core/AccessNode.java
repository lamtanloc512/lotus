package lotus.core;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import lotus.api.Access;
import lotus.api.Role;

/**
 * One node of an {@link AccessTree}: what a screen reader is told about one box.
 *
 * <p>Value type: immutable. Two nodes are equal when a reader would be told the same; the tree hands out the last
 * frame's instance for a node that is equal to it, so a changed node is one that is not the same instance.
 *
 * @param id       the node's id, stable while its box stays in the tree
 * @param path     the box's {@link NodeId}; the root's is {@link NodeId#ROOT}
 * @param access   what is said: the role always set, the name ({@link Access#label()}) when the box has one
 * @param bounds   where the box was laid out, before the offsets of the scrolling boxes around it
 * @param scrollX  how far this box's content is scrolled left, 0 when it does not scroll
 * @param scrollY  how far this box's content is scrolled up, 0 when it does not scroll
 * @param position its place in the windowed column it belongs to, from 1; 0 when it belongs to none
 * @param setSize  how many children that column has; 0 when it belongs to none
 * @param actions  what a reader may ask of it
 * @param children the ids of its child nodes, in reading order
 */
public record AccessNode(long id, NodeId path, Access access, Rect bounds, float scrollX, float scrollY, int position,
                         int setSize, Set<AccessAction> actions, List<Long> children) {

    public AccessNode {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(bounds, "bounds");
        if (access.role().isEmpty()) {
            throw new IllegalArgumentException("a node has a role");
        }
        actions = Set.copyOf(actions);
        children = List.copyOf(children);
    }

    /** Its role. */
    public Role role() {
        return access.role().orElseThrow();
    }

    /** Its name, empty when it has none. */
    public String name() {
        return access.label().orElse("");
    }
}
