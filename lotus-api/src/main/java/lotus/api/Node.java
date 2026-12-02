package lotus.api;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/**
 * An immutable element of a UI tree. Build nodes with a {@link Ui}.
 *
 * <p>Closed set: {@link Box}, {@link Text}, {@link Spacer} and {@link Keyed}. Switch over it without a
 * {@code default} branch, so adding a kind of node flags every place that must handle it.
 *
 * <p>Value type: immutable and thread-safe if its messages are.
 *
 * @param <M> the message type its handlers produce
 */
public sealed interface Node<M> permits Node.Box, Node.Text, Node.Spacer, Node.Keyed {

    /** This node with an identity among its siblings. */
    default Keyed<M> key(Object key) {
        return new Keyed<>(Key.of(key), this);
    }

    /**
     * A container laying out its children along an {@link Axis}.
     *
     * <p>Keyed children must have distinct keys.
     *
     * @param axis     the main axis
     * @param children the children, in order
     * @param style    the box's style
     * @param handlers the input handlers, in order
     * @param <M>      the message type
     */
    record Box<M>(Axis axis, List<Node<M>> children, Style style, List<Handler<M>> handlers) implements Node<M> {

        /**
         * @throws IllegalArgumentException if two keyed children share a key
         */
        public Box {
            Objects.requireNonNull(axis, "axis");
            Objects.requireNonNull(style, "style");
            children = List.copyOf(children);
            handlers = List.copyOf(handlers);
            var seen = new HashSet<Key>();
            for (var child : children) {
                if (child instanceof Keyed<M>(var key, var _) && !seen.add(key)) {
                    throw new IllegalArgumentException("duplicate key among siblings: " + key.value());
                }
            }
        }

        /** This box with {@code extra} combined over its style. */
        public Box<M> style(Style extra) {
            return new Box<>(axis, children, style.combine(extra), handlers);
        }

        /** The same padding on all four edges. */
        public Box<M> padding(float all) {
            return style(Style.empty().padding(Insets.all(all)));
        }

        /** This box with {@code insets} as padding. */
        public Box<M> padding(Insets insets) {
            return style(Style.empty().padding(insets));
        }

        /** This box with {@code gap} between children. */
        public Box<M> gap(float gap) {
            return style(Style.empty().gap(gap));
        }

        /** This box filled with {@code color}. */
        public Box<M> background(Color color) {
            return style(Style.empty().background(color));
        }

        /** This box with rounded corners. */
        public Box<M> radius(float radius) {
            return style(Style.empty().radius(radius));
        }

        /** This box with children aligned on the cross axis. */
        public Box<M> align(Align align) {
            return style(Style.empty().align(align));
        }

        /** This box at a fixed width, padding included. */
        public Box<M> width(float width) {
            return style(Style.empty().width(width));
        }

        /** This box at a fixed height, padding included. */
        public Box<M> height(float height) {
            return style(Style.empty().height(height));
        }

        /** This box at a fixed size, padding included. */
        public Box<M> size(float width, float height) {
            return style(Style.empty().width(width).height(height));
        }

        /** This box taking {@code grow} shares of its parent's free main-axis space. */
        public Box<M> grow(float grow) {
            return style(Style.empty().grow(grow));
        }

        /** This box with a {@code width}-pixel line in {@code color} inside its edges. */
        public Box<M> border(float width, Color color) {
            return style(Style.empty().border(Border.of(width, color)));
        }

        /** This box with {@code shadow} behind it. */
        public Box<M> shadow(Shadow shadow) {
            return style(Style.empty().shadow(shadow));
        }

        /** This box at most {@code width} wide, padding included. */
        public Box<M> maxWidth(float width) {
            return style(Style.empty().maxWidth(width));
        }

        /** This box, sending {@code message} when pressed. */
        public Box<M> onPress(M message) {
            var more = new ArrayList<Handler<M>>(handlers.size() + 1);
            more.addAll(handlers);
            more.add(new Handler.OnPress<>(message));
            return new Box<>(axis, children, style, more);
        }
    }

    /**
     * A run of text.
     *
     * @param content the text
     * @param style   the text's style
     * @param <M>     the message type
     */
    record Text<M>(String content, Style style) implements Node<M> {

        public Text {
            Objects.requireNonNull(content, "content");
            Objects.requireNonNull(style, "style");
        }

        /** This text with {@code extra} combined over its style. */
        public Text<M> style(Style extra) {
            return new Text<>(content, style.combine(extra));
        }

        /** This text at {@code size} logical pixels. */
        public Text<M> fontSize(float size) {
            return style(Style.empty().fontSize(size));
        }

        /** This text at {@code weight}. */
        public Text<M> fontWeight(FontWeight weight) {
            return style(Style.empty().fontWeight(weight));
        }

        /** This text in {@code color}. */
        public Text<M> color(Color color) {
            return style(Style.empty().color(color));
        }
        /** This text at a fixed width. */
        public Text<M> width(float width) {
            return style(Style.empty().width(width));
        }

        /** This text taking {@code grow} shares of its parent's free main-axis space. */
        public Text<M> grow(float grow) {
            return style(Style.empty().grow(grow));
        }

        /** This text in the font family {@code family}. */
        public Text<M> fontFamily(String family) {
            return style(Style.empty().fontFamily(family));
        }

        /** This text with lines {@code multiple} times the font size apart. */
        public Text<M> lineHeight(float multiple) {
            return style(Style.empty().lineHeight(multiple));
        }

        /** This text with {@code spacing} extra pixels after every character. */
        public Text<M> letterSpacing(float spacing) {
            return style(Style.empty().letterSpacing(spacing));
        }

        /** This text cut to {@code lines} lines, ending in an ellipsis if cut. */
        public Text<M> maxLines(int lines) {
            return style(Style.empty().maxLines(lines));
        }

        /** This text wrapping at most {@code width} wide. */
        public Text<M> maxWidth(float width) {
            return style(Style.empty().maxWidth(width));
        }
    }

    /**
     * Flexible empty space that takes a share of the free space on its parent's main axis.
     *
     * @param grow its share of the free space, relative to other spacers
     * @param <M>  the message type
     */
    record Spacer<M>(float grow) implements Node<M> {

        /**
         * @throws IllegalArgumentException if {@code grow} is not positive and finite
         */
        public Spacer {
            if (!Float.isFinite(grow) || grow <= 0) {
                throw new IllegalArgumentException("spacer grow must be finite and > 0, got " + grow);
            }
        }
    }

    /**
     * A node with an identity among its siblings.
     *
     * @param key  the identity
     * @param node the keyed node; never itself {@code Keyed}
     * @param <M>  the message type
     */
    record Keyed<M>(Key key, Node<M> node) implements Node<M> {

        /**
         * @throws IllegalArgumentException if {@code node} is already keyed
         */
        public Keyed {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(node, "node");
            if (node instanceof Keyed<M> inner) {
                throw new IllegalArgumentException(
                        "node is already keyed with " + inner.key().value() + "; call key() on the unkeyed node");
            }
        }

        /** The same node with a different key. */
        @Override
        public Keyed<M> key(Object key) {
            return new Keyed<>(Key.of(key), node);
        }
    }
}
