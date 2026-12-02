package lotus.core;

import java.util.Objects;
import lotus.api.FontWeight;
import lotus.api.Style;

/**
 * The text properties that decide a text's size: what a {@link TextMeasurer} needs.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param fontSize      font size in logical pixels, {@code > 0}
 * @param weight        font weight
 * @param lineHeight    line height as a multiple of the font size; {@code 0} means the font's own
 * @param letterSpacing extra space after every character, in logical pixels
 * @param maxLines      the most lines; {@code 0} means no limit
 * @param family        the font family; empty means the measurer's default
 * @param italic        slanted
 */
public record TextSpec(float fontSize, FontWeight weight, float lineHeight, float letterSpacing, int maxLines,
                       String family, boolean italic) {

    /**
     * @throws IllegalArgumentException if a value is out of range
     */
    public TextSpec {
        if (!Float.isFinite(fontSize) || fontSize <= 0) {
            throw new IllegalArgumentException("fontSize must be finite and > 0, got " + fontSize);
        }
        Objects.requireNonNull(weight, "weight");
        if (!Float.isFinite(lineHeight) || lineHeight < 0) {
            throw new IllegalArgumentException("lineHeight must be finite and >= 0, got " + lineHeight);
        }
        if (!Float.isFinite(letterSpacing)) {
            throw new IllegalArgumentException("letterSpacing must be finite, got " + letterSpacing);
        }
        if (maxLines < 0) {
            throw new IllegalArgumentException("maxLines must be >= 0, got " + maxLines);
        }
        Objects.requireNonNull(family, "family");
    }

    /** An upright spec. */
    public TextSpec(float fontSize, FontWeight weight, float lineHeight, float letterSpacing, int maxLines,
                    String family) {
        this(fontSize, weight, lineHeight, letterSpacing, maxLines, family, false);
    }

    /** A spec in the measurer's default family. */
    public TextSpec(float fontSize, FontWeight weight, float lineHeight, float letterSpacing, int maxLines) {
        this(fontSize, weight, lineHeight, letterSpacing, maxLines, "");
    }

    /** The spec a text with {@code style} is measured with; unset properties take their defaults. */
    public static TextSpec of(Style style) {
        return new TextSpec(
                (float) style.fontSize().orElse(TextMeasurer.DEFAULT_FONT_SIZE),
                style.fontWeight().orElse(FontWeight.REGULAR),
                (float) style.lineHeight().orElse(0),
                (float) style.letterSpacing().orElse(0),
                style.maxLines().orElse(0),
                style.fontFamily().orElse(""),
                style.italic().orElse(false));
    }

    /** A plain spec: {@code fontSize}, regular weight, default line height, no spacing, no line limit. */
    public static TextSpec of(float fontSize) {
        return new TextSpec(fontSize, FontWeight.REGULAR, 0, 0, 0);
    }

    /** This spec on one line: what a text input lays out. */
    public TextSpec singleLine() {
        return maxLines == 1 ? this : new TextSpec(fontSize, weight, lineHeight, letterSpacing, 1, family, italic);
    }
}
