package lotus.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;

/**
 * The layout phase: places a node tree in a viewport. A subset of flexbox driven by available width, so
 * text can wrap.
 *
 * <ul>
 *   <li>The root fills the viewport. Width flows down: a box hands its children its content width (its
 *       width minus padding); text wraps to the width it is given.</li>
 *   <li>A {@link Node.Box} lays its children out along its {@link Axis}, inside its padding, with its gap
 *       between adjacent children.</li>
 *   <li>Each child starts at its natural main-axis size: in a row its unwrapped width, in a column its
 *       height at the width it gets. Children with a {@code grow} (every {@link Node.Spacer}, and any node
 *       whose style sets {@code grow}) are flexible: they share the free space in proportion to their grow,
 *       and when the children overflow they give space back in the same proportion, never below zero.
 *       Other children are never shrunk.</li>
 *   <li>On the cross axis, {@link Align#STRETCH} (the default) gives every child without a fixed cross size
 *       the full content size, capped by its {@code maxWidth}; {@code START}, {@code CENTER} and
 *       {@code END} keep the child's natural size and position it.</li>
 *   <li>A fixed {@code width} or {@code height} replaces the natural one (padding included); {@code maxWidth}
 *       caps the width.</li>
 * </ul>
 *
 * <p>Pure: the same tree, viewport and measurer always give an equal {@link Measured}.
 */
public final class Layout {

    private static final float UNBOUNDED = Float.POSITIVE_INFINITY;

    private Layout() {
    }

    /** Places {@code root} in {@code viewport}. */
    public static <M> Measured<M> measure(Node<M> root, Size viewport, TextMeasurer text) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(viewport, "viewport");
        Objects.requireNonNull(text, "text");
        return new Measured<>(viewport, new Pass<M>(text).arrange(root, Rect.of(viewport)));
    }

    /** The size {@code node} would like with unlimited width: nothing wraps, nothing grows. */
    public static <M> Size intrinsic(Node<M> node, TextMeasurer text) {
        return size(node, UNBOUNDED, text);
    }

    /**
     * The size {@code node} would like when it may be at most {@code maxWidth} wide.
     *
     * @throws IllegalArgumentException if {@code maxWidth} is negative or NaN
     */
    public static <M> Size size(Node<M> node, float maxWidth, TextMeasurer text) {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(text, "text");
        if (Float.isNaN(maxWidth) || maxWidth < 0) {
            throw new IllegalArgumentException("maxWidth must be >= 0, got " + maxWidth);
        }
        return new Pass<M>(text).measure(node, maxWidth);
    }

    /** One layout run. Its memo is local mutation that never escapes the run (Red Book ch.14). */
    private static final class Pass<M> {

        private final TextMeasurer text;
        private final IdentityHashMap<Node<M>, Map<Float, Size>> memo = new IdentityHashMap<>();

        Pass(TextMeasurer text) {
            this.text = text;
        }

        // ---- measuring: the size a node wants within a width ---------------------------------

        Size measure(Node<M> node, float maxWidth) {
            var byWidth = memo.computeIfAbsent(node, n -> new HashMap<>());
            var cached = byWidth.get(maxWidth);
            if (cached != null) {
                return cached;
            }
            var style = style(node);
            float limit = Math.min(maxWidth, (float) style.maxWidth().orElse(UNBOUNDED));
            float fixedWidth = (float) style.width().orElse(-1);
            float available = fixedWidth >= 0 ? Math.min(fixedWidth, limit) : limit;
            Size natural = switch (node) {
                case Node.Box<M> box -> measureBox(box, available);
                case Node.Text<M> t -> text.measure(t.content(), TextSpec.of(t.style()), available);
                case Node.Spacer<M> _ -> Size.ZERO;
                case Node.Keyed<M>(var _, var inner) -> measure(inner, available);
            };
            float width = fixedWidth >= 0 ? available : Math.min(natural.width(), limit);
            var size = new Size(width, (float) style.height().orElse(natural.height()));
            byWidth.put(maxWidth, size);
            return size;
        }

        private Size measureBox(Node.Box<M> box, float available) {
            var pad = box.style().padding().orElse(Insets.ZERO);
            float inner = Math.max(0, available - pad.horizontal());
            var children = box.children();
            float main = gaps(box);
            float cross = 0;
            if (box.axis() == Axis.ROW) {
                float[] widths = rowWidths(box, inner);
                for (int i = 0; i < children.size(); i++) {
                    main += widths[i];
                    cross = Math.max(cross, measure(children.get(i), widths[i]).height());
                }
                return new Size(main + pad.horizontal(), cross + pad.vertical());
            }
            for (var child : children) {
                var s = measure(child, inner);
                main += s.height();
                cross = Math.max(cross, s.width());
            }
            return new Size(cross + pad.horizontal(), main + pad.vertical());
        }

        /** The widths of a row's children when its content may be {@code inner} wide. */
        private float[] rowWidths(Node.Box<M> box, float inner) {
            var children = box.children();
            float[] basis = new float[children.size()];
            for (int i = 0; i < basis.length; i++) {
                basis[i] = measure(children.get(i), UNBOUNDED).width();
            }
            return flex(children, basis, inner - sum(basis) - gaps(box));
        }

        /** Distributes {@code free} (negative when overflowing) among the growers; others keep their basis. */
        private float[] flex(List<Node<M>> children, float[] basis, float free) {
            float totalGrow = 0;
            for (var child : children) {
                totalGrow += grow(child);
            }
            float[] out = basis.clone();
            if (totalGrow == 0 || !Float.isFinite(free)) {
                return out;
            }
            for (int i = 0; i < out.length; i++) {
                float g = grow(children.get(i));
                if (g > 0) {
                    out[i] = Math.max(0, basis[i] + free * g / totalGrow);
                }
            }
            return out;
        }

        // ---- arranging: placing a node in a rectangle -----------------------------------------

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
            var children = box.children();
            int n = children.size();

            float[] main;
            float[] cross = new float[n];
            if (row) {
                main = rowWidths(box, content.width());
                for (int i = 0; i < n; i++) {
                    var child = children.get(i);
                    boolean stretch = align == Align.STRETCH && style(child).height().isEmpty();
                    cross[i] = stretch ? content.height() : measure(child, main[i]).height();
                }
            } else {
                float[] basis = new float[n];
                for (int i = 0; i < n; i++) {
                    var child = children.get(i);
                    var s = style(child);
                    boolean stretch = align == Align.STRETCH && s.width().isEmpty();
                    cross[i] = stretch
                            ? Math.min(content.width(), (float) s.maxWidth().orElse(UNBOUNDED))
                            : measure(child, content.width()).width();
                    basis[i] = measure(child, cross[i]).height();
                }
                main = flex(children, basis, content.height() - sum(basis) - gaps(box));
            }

            var placed = new ArrayList<LayoutBox<M>>(n);
            float cursor = row ? content.x() : content.y();
            float availCross = row ? content.height() : content.width();
            for (int i = 0; i < n; i++) {
                float offset = switch (align) {
                    case START, STRETCH -> 0;
                    case CENTER -> (availCross - cross[i]) / 2;
                    case END -> availCross - cross[i];
                };
                var r = row
                        ? new Rect(cursor, content.y() + offset, main[i], cross[i])
                        : new Rect(content.x() + offset, cursor, cross[i], main[i]);
                placed.add(arrange(children.get(i), r));
                cursor += main[i] + gap;
            }
            return new LayoutBox<>(box, rect, placed);
        }

        // ---- helpers ---------------------------------------------------------------------------

        private static float sum(float[] values) {
            float s = 0;
            for (float v : values) {
                s += v;
            }
            return s;
        }

        private static <M> float gaps(Node.Box<M> box) {
            int n = box.children().size();
            return n > 1 ? (float) box.style().gap().orElse(0) * (n - 1) : 0;
        }

        /** The node's style; a spacer has none. */
        private static <M> Style style(Node<M> node) {
            return switch (node) {
                case Node.Box<M> b -> b.style();
                case Node.Text<M> t -> t.style();
                case Node.Spacer<M> _ -> Style.empty();
                case Node.Keyed<M>(var _, var inner) -> style(inner);
            };
        }

        /** The node's share of free space: a spacer's grow, or the style's, else 0. */
        private static <M> float grow(Node<M> node) {
            return switch (node) {
                case Node.Spacer<M>(var g) -> g;
                case Node.Keyed<M>(var _, var inner) -> grow(inner);
                case Node.Box<M> _, Node.Text<M> _ -> (float) style(node).grow().orElse(0);
            };
        }
    }
}
