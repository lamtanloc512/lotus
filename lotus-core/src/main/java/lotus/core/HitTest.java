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

    /**
     * The placed nodes under {@code p}, from the root down to the deepest. Empty if {@code p} is outside. A box
     * that lets the pointer through ({@link lotus.api.Style#passThrough}, inherited) is on the path only when
     * something under the point inside it takes the pointer; otherwise the search goes on below it.
     */
    public static <M> List<LayoutBox<M>> path(Measured<M> measured, Point p) {
        Objects.requireNonNull(measured, "measured");
        Objects.requireNonNull(p, "p");
        var out = new ArrayList<LayoutBox<M>>();
        if (!hit(measured.root(), p, false, measured.offsets(), out)) {
            return List.of();
        }
        return List.copyOf(out);
    }

    /** Adds {@code box} and the path under it to {@code out} when the point hits it; {@code through}: inherited. */
    private static <M> boolean hit(LayoutBox<M> box, Point p, boolean through, Offsets offsets,
                                   List<LayoutBox<M>> out) {
        if (!box.bounds().contains(p)) {
            return false;
        }
        boolean passes = box.content() instanceof Node.Box<M> b ? b.style().passThrough().orElse(through) : through;
        out.add(box);
        var children = box.children();
        var inner = children.isEmpty() ? p : offsets.inside(box, p);
        for (int i = children.size() - 1; i >= 0; i--) {
            if (hit(children.get(i), inner, passes, offsets, out)) {
                return true;
            }
        }
        if (passes) {
            out.removeLast();
            return false;
        }
        return true;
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
        var path = path(measured, p);
        for (int i = path.size() - 1; i >= 0; i--) {
            if (pressable(path.get(i))) {
                return pressMessage(path.get(i), measured.screen(path, i), window);
            }
        }
        return Optional.empty();
    }

    /** {@code true} if {@code box} handles presses ({@link Handler.OnPress} or {@link Handler.OnPressAt}). */
    public static boolean pressable(LayoutBox<?> box) {
        if (box.content() instanceof Node.Box<?> b) {
            for (var h : b.handlers()) {
                if (h instanceof Handler.OnPress<?> || h instanceof Handler.OnPressAt<?>) {
                    return true;
                }
            }
        }
        return false;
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
     * The message {@code box}, standing at {@code at} on screen, sends when pressed with {@code held} on
     * {@code platform}: the {@link Handler.OnPressHeld} for exactly those modifiers, else what
     * {@link #pressMessage(LayoutBox, Rect, Rect)} gives.
     */
    public static <M> Optional<M> pressMessage(LayoutBox<M> box, Rect at, Rect window,
                                               java.util.Set<lotus.api.Modifier> held, lotus.api.Platform platform) {
        var plain = pressMessage(box, at, window);
        if (plain.isEmpty() || held.isEmpty() || !(box.content() instanceof Node.Box<M> b)) {
            return plain;
        }
        for (var handler : b.handlers()) {
            if (handler instanceof Handler.OnPressHeld<M> h && h.held(platform).equals(held)) {
                return Optional.of(h.message());
            }
        }
        return plain;
    }

    /**
     * The message {@code box} sends when pressed in a window with {@code window}'s size, if it handles presses:
     * an {@link Handler.OnPressAt} is given the box's place, {@code at} on screen.
     */
    public static <M> Optional<M> pressMessage(LayoutBox<M> box, Rect at, Rect window) {
        if (box.content() instanceof Node.Box<M> b) {
            for (var handler : b.handlers()) {
                switch (handler) {
                    case Handler.OnPress<M>(var message) -> {
                        return Optional.of(message);
                    }
                    case Handler.OnPressAt<M> pressAt -> {
                        return Optional.of(pressAt.message(new lotus.api.Anchor(at.x(), at.y(), window.width(),
                                window.height(), at.width(), at.height())));
                    }
                    default -> {
                    }
                }
            }
        }
        return Optional.empty();
    }
}
