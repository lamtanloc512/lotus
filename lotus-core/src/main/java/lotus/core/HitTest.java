package lotus.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Handler;
import lotus.api.Node;

/**
 * Finds what is under a point. Runs after layout and before paint, so hover and presses always see the
 * frame being drawn.
 *
 * <p>Later siblings are drawn on top, so they are searched first. A child is only reachable inside its
 * parent's bounds: content that overflows its parent cannot be hit.
 *
 * <p>Pure.
 */
public final class HitTest {

    private HitTest() {
    }

    /** The placed nodes under {@code p}, from the root down to the deepest. Empty if {@code p} is outside. */
    public static <M> List<LayoutBox<M>> path(Measured<M> measured, Point p) {
        Objects.requireNonNull(measured, "measured");
        Objects.requireNonNull(p, "p");
        var out = new ArrayList<LayoutBox<M>>();
        var current = measured.root();
        if (!current.bounds().contains(p)) {
            return List.of();
        }
        out.add(current);
        descend:
        while (true) {
            var children = current.children();
            for (int i = children.size() - 1; i >= 0; i--) {
                var child = children.get(i);
                if (child.bounds().contains(p)) {
                    out.add(child);
                    current = child;
                    continue descend;
                }
            }
            return List.copyOf(out);
        }
    }

    /** The deepest node under {@code p} that handles a press. */
    public static <M> Optional<LayoutBox<M>> pressableAt(Measured<M> measured, Point p) {
        var path = path(measured, p);
        for (int i = path.size() - 1; i >= 0; i--) {
            if (pressMessage(path.get(i)).isPresent()) {
                return Optional.of(path.get(i));
            }
        }
        return Optional.empty();
    }

    /** The message a press at {@code p} sends, if any node under it handles presses. */
    public static <M> Optional<M> pressAt(Measured<M> measured, Point p) {
        return pressableAt(measured, p).flatMap(HitTest::pressMessage);
    }

    /** The message {@code box} sends when pressed, if it handles presses. */
    public static <M> Optional<M> pressMessage(LayoutBox<M> box) {
        if (box.content() instanceof Node.Box<M> b) {
            for (var handler : b.handlers()) {
                if (handler instanceof Handler.OnPress<M>(var message)) {
                    return Optional.of(message);
                }
            }
        }
        return Optional.empty();
    }
}
