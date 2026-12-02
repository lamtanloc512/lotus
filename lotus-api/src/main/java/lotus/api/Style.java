package lotus.api;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Consumer;

/**
 * Visual and sizing properties of a node. Each property is either set or unset.
 *
 * <p>Monoid: {@link #empty()} with {@link #combine}: a property set on the right overrides the left.
 * <ul>
 *   <li>Associativity: {@code a.combine(b).combine(c).equals(a.combine(b.combine(c)))}</li>
 *   <li>Identity: {@code empty().combine(a).equals(a) && a.combine(empty()).equals(a)}</li>
 *   <li>Right wins: if {@code b} sets a property, {@code a.combine(b)} has {@code b}'s value</li>
 * </ul>
 *
 * <p>Value type: immutable and thread-safe. Every "setter" returns a new style.
 */
public final class Style {

    private static final Style EMPTY = new Builder().build();

    // null means "unset"; accessors expose these as Optional / OptionalDouble (Effective Java Item 55)
    private final Insets padding;
    private final Float gap;
    private final Color background;
    private final Float radius;
    private final Align align;
    private final Color color;
    private final Float fontSize;
    private final FontWeight fontWeight;
    private final Float width;
    private final Float height;
    private final Float grow;

    private Style(Builder b) {
        padding = b.padding;
        gap = b.gap;
        background = b.background;
        radius = b.radius;
        align = b.align;
        color = b.color;
        fontSize = b.fontSize;
        fontWeight = b.fontWeight;
        width = b.width;
        height = b.height;
        grow = b.grow;
    }

    /** A style with no property set; the identity of {@link #combine}. */
    public static Style empty() {
        return EMPTY;
    }

    /** Properties set in {@code other} override those in this style. */
    public Style combine(Style other) {
        Objects.requireNonNull(other, "other");
        if (other == EMPTY) {
            return this;
        }
        return with(b -> {
            if (other.padding != null) b.padding = other.padding;
            if (other.gap != null) b.gap = other.gap;
            if (other.background != null) b.background = other.background;
            if (other.radius != null) b.radius = other.radius;
            if (other.align != null) b.align = other.align;
            if (other.color != null) b.color = other.color;
            if (other.fontSize != null) b.fontSize = other.fontSize;
            if (other.fontWeight != null) b.fontWeight = other.fontWeight;
            if (other.width != null) b.width = other.width;
            if (other.height != null) b.height = other.height;
            if (other.grow != null) b.grow = other.grow;
        });
    }

    /** Space inside the box, around its children. */
    public Style padding(Insets value) {
        Objects.requireNonNull(value, "padding");
        return with(b -> b.padding = value);
    }

    /**
     * Space between adjacent children, in logical pixels.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style gap(float value) {
        var v = nonNegative("gap", value);
        return with(b -> b.gap = v);
    }

    /** Fill colour behind the content. */
    public Style background(Color value) {
        Objects.requireNonNull(value, "background");
        return with(b -> b.background = value);
    }

    /**
     * Corner radius, in logical pixels.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style radius(float value) {
        var v = nonNegative("radius", value);
        return with(b -> b.radius = v);
    }

    /** Cross-axis alignment of children. */
    public Style align(Align value) {
        Objects.requireNonNull(value, "align");
        return with(b -> b.align = value);
    }

    /** Text colour. */
    public Style color(Color value) {
        Objects.requireNonNull(value, "color");
        return with(b -> b.color = value);
    }

    /**
     * Font size, in logical pixels.
     *
     * @throws IllegalArgumentException if not positive, NaN or infinite
     */
    public Style fontSize(float value) {
        if (!Float.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException("fontSize must be finite and > 0, got " + value);
        }
        return with(b -> b.fontSize = value);
    }

    /** Font weight. */
    public Style fontWeight(FontWeight value) {
        Objects.requireNonNull(value, "fontWeight");
        return with(b -> b.fontWeight = value);
    }

    /**
     * A fixed width in logical pixels, padding included. Replaces the intrinsic width and is not stretched.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style width(float value) {
        var v = nonNegative("width", value);
        return with(b -> b.width = v);
    }

    /**
     * A fixed height in logical pixels, padding included. Replaces the intrinsic height and is not
     * stretched.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style height(float value) {
        var v = nonNegative("height", value);
        return with(b -> b.height = v);
    }

    /**
     * This node's share of the free space on its parent's main axis, added to its own size. 0 (the default)
     * takes no share.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style grow(float value) {
        var v = nonNegative("grow", value);
        return with(b -> b.grow = v);
    }

    /** The padding, if set. */
    public Optional<Insets> padding() {
        return Optional.ofNullable(padding);
    }

    /** The gap between children, if set. */
    public OptionalDouble gap() {
        return optional(gap);
    }

    /** The background colour, if set. */
    public Optional<Color> background() {
        return Optional.ofNullable(background);
    }

    /** The corner radius, if set. */
    public OptionalDouble radius() {
        return optional(radius);
    }

    /** The cross-axis alignment, if set. */
    public Optional<Align> align() {
        return Optional.ofNullable(align);
    }

    /** The text colour, if set. */
    public Optional<Color> color() {
        return Optional.ofNullable(color);
    }

    /** The font size, if set. */
    public OptionalDouble fontSize() {
        return optional(fontSize);
    }

    /** The font weight, if set. */
    public Optional<FontWeight> fontWeight() {
        return Optional.ofNullable(fontWeight);
    }

    /** The fixed width, if set. */
    public OptionalDouble width() {
        return optional(width);
    }

    /** The fixed height, if set. */
    public OptionalDouble height() {
        return optional(height);
    }

    /** The share of free space, if set. */
    public OptionalDouble grow() {
        return optional(grow);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Style s
                && Objects.equals(padding, s.padding)
                && Objects.equals(gap, s.gap)
                && Objects.equals(background, s.background)
                && Objects.equals(radius, s.radius)
                && align == s.align
                && Objects.equals(color, s.color)
                && Objects.equals(fontSize, s.fontSize)
                && fontWeight == s.fontWeight
                && Objects.equals(width, s.width)
                && Objects.equals(height, s.height)
                && Objects.equals(grow, s.grow);
    }

    @Override
    public int hashCode() {
        return Objects.hash(padding, gap, background, radius, align, color, fontSize, fontWeight, width, height, grow);
    }

    @Override
    public String toString() {
        var b = new StringBuilder("Style[");
        append(b, "padding", padding);
        append(b, "gap", gap);
        append(b, "background", background);
        append(b, "radius", radius);
        append(b, "align", align);
        append(b, "color", color);
        append(b, "fontSize", fontSize);
        append(b, "fontWeight", fontWeight);
        append(b, "width", width);
        append(b, "height", height);
        append(b, "grow", grow);
        if (b.charAt(b.length() - 1) == ' ') {
            b.setLength(b.length() - 2);
        }
        return b.append(']').toString();
    }

    /** A copy of this style with {@code change} applied; the builder never escapes the call. */
    private Style with(Consumer<Builder> change) {
        var b = new Builder(this);
        change.accept(b);
        return new Style(b);
    }

    private static OptionalDouble optional(Float value) {
        return value == null ? OptionalDouble.empty() : OptionalDouble.of(value);
    }

    private static void append(StringBuilder b, String name, Object value) {
        if (value != null) {
            b.append(name).append('=').append(value).append(", ");
        }
    }

    private static Float nonNegative(String name, float value) {
        if (!Float.isFinite(value) || value < 0) {
            throw new IllegalArgumentException(name + " must be finite and >= 0, got " + value);
        }
        return value == 0f ? 0f : value; // folds -0.0 into 0.0 so equals() is not surprised
    }

    /** Mutable scratch space for building one style; local to {@link #with} and {@link #EMPTY}. */
    private static final class Builder {
        Insets padding;
        Float gap;
        Color background;
        Float radius;
        Align align;
        Color color;
        Float fontSize;
        FontWeight fontWeight;
        Float width;
        Float height;
        Float grow;

        Builder() {
        }

        Builder(Style s) {
            padding = s.padding;
            gap = s.gap;
            background = s.background;
            radius = s.radius;
            align = s.align;
            color = s.color;
            fontSize = s.fontSize;
            fontWeight = s.fontWeight;
            width = s.width;
            height = s.height;
            grow = s.grow;
        }

        Style build() {
            return new Style(this);
        }
    }
}
