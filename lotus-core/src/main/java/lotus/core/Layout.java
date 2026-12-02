package lotus.core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;

/**
 * The layout phase: places a node tree in a viewport. A subset of flexbox.
 *
 * <ul>
 *   <li>A {@link Node.Box} lays its children out along its {@link Axis}, inside its padding, with its gap
 *       between adjacent children.</li>
 *   <li>Each child takes its intrinsic size on the main axis; {@link Node.Spacer}s share the free space in
 *       proportion to their {@code grow}. Children are never shrunk: content wider than the box
 *       overflows.</li>
 *   <li>On the cross axis, {@link Align#STRETCH} (the default) gives every child the full content size;
 *       {@code START}, {@code CENTER} and {@code END} keep the child's intrinsic size and position it.</li>
 *   <li>A box's intrinsic size is the sum of its children's on the main axis plus gaps, the largest on the
 *       cross axis, plus padding. Text is measured by a {@link TextMeasurer}; a spacer is zero.</li>
 *   <li>The root fills the viewport.</li>
 * </ul>
 *
 * <p>Pure: the same tree, viewport and measurer always give an equal {@link Measured}.
 */
public final class Layout {

    private Layout() {
    }

    /** Places {@code root} in {@code viewport}. */
    public static <M> Measured<M> measure(Node<M> root, Size viewport, TextMeasurer text) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(viewport, "viewport");
        Objects.requireNonNull(text, "text");
        return new Measured<>(viewport, new Pass<M>(text).arrange(root, Rect.of(viewport)));
    }

    /** The size {@code node} would like, before any stretching or spacer growth. */
    public static <M> Size intrinsic(Node<M> node, TextMeasurer text) {
        return new Pass<M>(Objects.requireNonNull(text, "text")).intrinsic(Objects.requireNonNull(node, "node"));
    }

    /** One layout run. Its memo is local mutation that never escapes the run (Red Book ch.14). */
    private static final class Pass<M> {

        private final TextMeasurer text;
        private final IdentityHashMap<Node<M>, Size> memo = new IdentityHashMap<>();

        Pass(TextMeasurer text) {
            this.text = text;
        }

        Size intrinsic(Node<M> node) {
            var cached = memo.get(node);
            if (cached != null) {
                return cached;
            }
            Size size = switch (node) {
                case Node.Box<M> box -> intrinsicBox(box);
                case Node.Text<M> t -> text.measure(t.content(),
                        (float) t.style().fontSize().orElse(TextMeasurer.DEFAULT_FONT_SIZE),
                        t.style().fontWeight().orElse(FontWeight.REGULAR));
                case Node.Spacer<M> _ -> Size.ZERO;
                case Node.Keyed<M>(var _, var inner) -> intrinsic(inner);
            };
            memo.put(node, size);
            return size;
        }

        private Size intrinsicBox(Node.Box<M> box) {
            boolean row = box.axis() == Axis.ROW;
            float main = 0;
            float cross = 0;
            for (var child : box.children()) {
                var s = intrinsic(child);
                main += row ? s.width() : s.height();
                cross = Math.max(cross, row ? s.height() : s.width());
            }
            main += gaps(box);
            var pad = box.style().padding().orElse(Insets.ZERO);
            return row
                    ? new Size(main + pad.horizontal(), cross + pad.vertical())
                    : new Size(cross + pad.horizontal(), main + pad.vertical());
        }

        LayoutBox<M> arrange(Node<M> node, Rect rect) {
            return switch (node) {
                case Node.Box<M> box -> arrangeBox(box, rect);
                case Node.Text<M> _, Node.Spacer<M> _ -> new LayoutBox<>(node, rect, List.of());
                case Node.Keyed<M>(var _, var inner) -> new LayoutBox<>(node, rect, arrange(inner, rect).children());
            };
        }

        private LayoutBox<M> arrangeBox(Node.Box<M> box, Rect rect) {
            boolean row = box.axis() == Axis.ROW;
            var content = rect.inset(box.style().padding().orElse(Insets.ZERO));
            float gap = (float) box.style().gap().orElse(0);
            var align = box.style().align().orElse(Align.STRETCH);
            float availMain = row ? content.width() : content.height();
            float availCross = row ? content.height() : content.width();

            float used = gaps(box);
            float totalGrow = 0;
            for (var child : box.children()) {
                if (unwrap(child) instanceof Node.Spacer<M>(var grow)) {
                    totalGrow += grow;
                } else {
                    var s = intrinsic(child);
                    used += row ? s.width() : s.height();
                }
            }
            float free = Math.max(0, availMain - used);

            var placed = new ArrayList<LayoutBox<M>>(box.children().size());
            float cursor = row ? content.x() : content.y();
            for (var child : box.children()) {
                var s = intrinsic(child);
                float main = unwrap(child) instanceof Node.Spacer<M>(var grow)
                        ? free * grow / totalGrow
                        : (row ? s.width() : s.height());
                float cross = align == Align.STRETCH ? availCross : (row ? s.height() : s.width());
                float offset = switch (align) {
                    case START, STRETCH -> 0;
                    case CENTER -> (availCross - cross) / 2;
                    case END -> availCross - cross;
                };
                var r = row
                        ? new Rect(cursor, content.y() + offset, main, cross)
                        : new Rect(content.x() + offset, cursor, cross, main);
                placed.add(arrange(child, r));
                cursor += main + gap;
            }
            return new LayoutBox<>(box, rect, placed);
        }

        private static <M> float gaps(Node.Box<M> box) {
            int n = box.children().size();
            return n > 1 ? (float) box.style().gap().orElse(0) * (n - 1) : 0;
        }

        private static <M> Node<M> unwrap(Node<M> node) {
            return node instanceof Node.Keyed<M>(var _, var inner) ? inner : node;
        }
    }
}
