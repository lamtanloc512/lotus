package lotus.api;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Visual properties of a node. Each property is either set or unset.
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

    private static final Style EMPTY = new Style(null, null, null, null, null, null, null, null);

    // null means "unset"; accessors expose these as Optional / OptionalDouble (Effective Java Item 55)
    private final Insets padding;
    private final Float gap;
    private final Color background;
    private final Float radius;
    private final Align align;
    private final Color color;
    private final Float fontSize;
    private final FontWeight fontWeight;

    private Style(Insets padding, Float gap, Color background, Float radius,
                  Align align, Color color, Float fontSize, FontWeight fontWeight) {
        this.padding = padding;
        this.gap = gap;
        this.background = background;
        this.radius = radius;
        this.align = align;
        this.color = color;
        this.fontSize = fontSize;
        this.fontWeight = fontWeight;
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
        return new Style(
                other.padding != null ? other.padding : padding,
                other.gap != null ? other.gap : gap,
                other.background != null ? other.background : background,
                other.radius != null ? other.radius : radius,
                other.align != null ? other.align : align,
                other.color != null ? other.color : color,
                other.fontSize != null ? other.fontSize : fontSize,
                other.fontWeight != null ? other.fontWeight : fontWeight);
    }

    /** Space inside the box, around its children. */
    public Style padding(Insets value) {
        Objects.requireNonNull(value, "padding");
        return new Style(value, gap, background, radius, align, color, fontSize, fontWeight);
    }

    /**
     * Space between adjacent children, in logical pixels.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style gap(float value) {
        return new Style(padding, nonNegative("gap", value), background, radius, align, color, fontSize, fontWeight);
    }

    /** Fill colour behind the content. */
    public Style background(Color value) {
        Objects.requireNonNull(value, "background");
        return new Style(padding, gap, value, radius, align, color, fontSize, fontWeight);
    }

    /**
     * Corner radius, in logical pixels.
     *
     * @throws IllegalArgumentException if negative, NaN or infinite
     */
    public Style radius(float value) {
        return new Style(padding, gap, background, nonNegative("radius", value), align, color, fontSize, fontWeight);
    }

    /** Cross-axis alignment of children. */
    public Style align(Align value) {
        Objects.requireNonNull(value, "align");
        return new Style(padding, gap, background, radius, value, color, fontSize, fontWeight);
    }

    /** Text colour. */
    public Style color(Color value) {
        Objects.requireNonNull(value, "color");
        return new Style(padding, gap, background, radius, align, value, fontSize, fontWeight);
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
        return new Style(padding, gap, background, radius, align, color, value, fontWeight);
    }

    /** Font weight. */
    public Style fontWeight(FontWeight value) {
        Objects.requireNonNull(value, "fontWeight");
        return new Style(padding, gap, background, radius, align, color, fontSize, value);
    }

    /** The padding, if set. */
    public Optional<Insets> padding() {
        return Optional.ofNullable(padding);
    }

    /** The gap between children, if set. */
    public OptionalDouble gap() {
        return gap == null ? OptionalDouble.empty() : OptionalDouble.of(gap);
    }

    /** The background colour, if set. */
    public Optional<Color> background() {
        return Optional.ofNullable(background);
    }

    /** The corner radius, if set. */
    public OptionalDouble radius() {
        return radius == null ? OptionalDouble.empty() : OptionalDouble.of(radius);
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
        return fontSize == null ? OptionalDouble.empty() : OptionalDouble.of(fontSize);
    }

    /** The font weight, if set. */
    public Optional<FontWeight> fontWeight() {
        return Optional.ofNullable(fontWeight);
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
                && fontWeight == s.fontWeight;
    }

    @Override
    public int hashCode() {
        return Objects.hash(padding, gap, background, radius, align, color, fontSize, fontWeight);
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
        if (b.charAt(b.length() - 1) == ' ') {
            b.setLength(b.length() - 2);
        }
        return b.append(']').toString();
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
}
