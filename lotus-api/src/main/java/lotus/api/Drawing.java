package lotus.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A vector drawing of {@code width} by {@code height} units: paths and one-line labels, painted in order. Shown by
 * {@link Node.Drawing}, which scales it as a whole, so labels stay where the paths put them. A diagram is one.
 * Value type.
 *
 * @param width  its natural width, in logical pixels
 * @param height its natural height
 * @param shapes what it holds, painted first to last
 */
public record Drawing(float width, float height, List<Shape> shapes) {

    /** @throws IllegalArgumentException if a side is not positive */
    public Drawing {
        shapes = List.copyOf(shapes);
        if (!(width > 0) || !(height > 0)) {
            throw new IllegalArgumentException("a drawing needs a positive size: " + width + "x" + height);
        }
    }

    /** Something drawn. */
    public sealed interface Shape permits Path, Label {
    }

    /**
     * An SVG path ({@code d}), filled with {@code fill} (non-zero), then stroked with {@code stroke}, round joins.
     *
     * @param d           SVG path data in the drawing's units
     * @param fill        the colour inside, if any
     * @param stroke      the line's colour, if any
     * @param strokeWidth the line's width
     * @param dash        a dash length for a dashed line, or 0 for a solid one
     */
    public record Path(String d, Optional<Color> fill, Optional<Color> stroke, float strokeWidth, float dash)
            implements Shape {
        public Path {
            Objects.requireNonNull(d, "d");
            Objects.requireNonNull(fill, "fill");
            Objects.requireNonNull(stroke, "stroke");
        }

        /** {@code d} stroked {@code width} wide in {@code color}. */
        public static Path line(String d, Color color, float width) {
            return new Path(d, Optional.empty(), Optional.of(color), width, 0);
        }

        /** {@code d} filled with {@code color}. */
        public static Path filled(String d, Color color) {
            return new Path(d, Optional.of(color), Optional.empty(), 0, 0);
        }
    }

    /** Where a label stands along its line. */
    public enum Anchor {
        START, MIDDLE, END
    }

    /**
     * One line of text whose middle is at {@code y}, starting, centred or ending at {@code x} as {@code anchor} says,
     * in the node's font family at {@code size}.
     */
    public record Label(float x, float y, String text, float size, Color color, FontWeight weight, Anchor anchor)
            implements Shape {
        public Label {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(color, "color");
            Objects.requireNonNull(weight, "weight");
            Objects.requireNonNull(anchor, "anchor");
        }
    }
}
