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
            if (pressable(path.get(i))) {
                return Optional.of(path.get(i));
            }
        }
        return Optional.empty();
    }

    /** The message a press at {@code p} sends, if any node under it handles presses. */
    public static <M> Optional<M> pressAt(Measured<M> measured, Point p) {
        var window = measured.root().bounds();
        return pressableAt(measured, p).flatMap(b -> pressMessage(b, window));
    }

    /** {@code true} if {@code box} handles presses ({@link Handler.OnPress} or {@link Handler.OnPressAt}). */
    public static boolean pressable(LayoutBox<?> box) {
        return box.content() instanceof Node.Box<?> b && b.handlers().stream()
                .anyMatch(h -> h instanceof Handler.OnPress<?> || h instanceof Handler.OnPressAt<?>);
    }

    /** The message {@code box} sends when pressed, if it handles presses with {@link Handler.OnPress}. */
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

    /**
     * The message {@code box} sends when pressed in a window with {@code window}'s size, if it handles presses:
     * an {@link Handler.OnPressAt} is given the box's place.
     */
    public static <M> Optional<M> pressMessage(LayoutBox<M> box, Rect window) {
        if (box.content() instanceof Node.Box<M> b) {
            for (var handler : b.handlers()) {
                switch (handler) {
                    case Handler.OnPress<M>(var message) -> {
                        return Optional.of(message);
                    }
                    case Handler.OnPressAt<M> at -> {
                        var r = box.bounds();
                        return Optional.of(at.message(new lotus.api.Anchor(r.x(), r.y(), window.width(), window.height(),
                                r.width(), r.height())));
                    }
                    default -> {
                    }
                }
            }
        }
        return Optional.empty();
    }
}
