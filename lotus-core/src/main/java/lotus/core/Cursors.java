package lotus.core;

import java.util.List;
import java.util.function.Predicate;
import lotus.api.Cursor;
import lotus.api.Handler;
import lotus.api.Node;
import lotus.api.Style;

/**
 * The mouse pointer's shape over a placed frame, as CSS {@code cursor} decides it. Pure: it reads the frame and a
 * point, and nothing else.
 *
 * <p>From the node under the pointer outwards, the first of these decides:
 * <ol>
 *   <li>a node whose style sets {@link Style#cursor};</li>
 *   <li>a text input: the I-beam; an editor: the I-beam over its text (not its line numbers or minimap);</li>
 *   <li>a selectable text ({@link Style#selectable}): the I-beam, decided by the nearest node around it that makes it
 *       selectable, unless a node with a cursor style or a pressable box lies nearer the pointer (a link, a button);</li>
 *   <li>a box with a drag handler, unless a pressable node lies nearer the pointer (it takes the press): resize
 *       arrows along the axis it is dragged on;</li>
 * </ol>
 * and with none of them, the arrow. A pressable box is not a hand: the hand is for links, and a view says so.
 *
 * <p>Laws (see {@code CursorsLawsTest}): the shape depends on the frame and the point only; a style on a box
 * reaches everything inside it that sets none of its own; no style anywhere over a box that is neither text,
 * dragged nor inside such a box gives the arrow; a selectable text with no cursor style around it is the I-beam.
 */
final class Cursors {

    private Cursors() {
    }

    /**
     * The shape at {@code at}.
     *
     * @param placed the frame on screen
     * @param at     the pointer
     * @param onText whether a point is on the text of the editor under it, not its line numbers or minimap
     */
    static <M> Cursor at(Measured<M> placed, Point at, Predicate<Point> onText) {
        List<LayoutBox<M>> path = HitTest.path(placed, at);
        boolean pressable = false;
        boolean text = false; // over a text whose selectability is still to be decided by a node around it
        for (int i = path.size() - 1; i >= 0; i--) {
            var box = path.get(i);
            var content = box.content();
            var style = styleOf(content);
            var own = style.cursor();
            if (own.isPresent()) {
                return own.get();
            }
            text = text || content instanceof Node.Text<M>;
            if (text && style.selectable().isPresent()) {
                if (style.selectable().get()) {
                    return Cursor.TEXT;
                }
                text = false;
            }
            if (content instanceof Node.Input<M>) {
                return Cursor.TEXT;
            }
            if (content instanceof Node.Editor<M> && onText.test(at)) {
                return Cursor.TEXT;
            }
            if (content instanceof Node.Box<M> b) {
                pressable |= HitTest.pressable(box);
                text &= !pressable;
                var drag = b.handlers().stream().filter(Handler.OnDrag.class::isInstance)
                        .map(h -> (Handler.OnDrag<?>) h).findFirst();
                if (drag.isPresent() && !pressable) {
                    return Pointer.shape(drag.get());
                }
            }
        }
        return Cursor.ARROW;
    }

    /** The style a node carries; none for a node without one. */
    private static Style styleOf(Node<?> node) {
        return switch (node) {
            case Node.Box<?> b -> b.style();
            case Node.Text<?> t -> t.style();
            case Node.Input<?> i -> i.style();
            case Node.Editor<?> e -> e.style();
            case Node.Graphic<?> g -> g.style();
            case Node.Picture<?> p -> p.style();
            case Node.Drawing<?> d -> d.style();
            case Node.Grid<?> g -> g.style();
            default -> Style.empty();
        };
    }
}
