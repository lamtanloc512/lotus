package lotus.render;

import java.util.Objects;
import lotus.api.Color;

/**
 * How a tree is drawn where its styles say nothing.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param background the window colour behind everything
 * @param text       the colour of text whose style sets none
 * @param accent     the focus ring, and (lighter) the text selection: a theme's {@code ring} token
 * @param scale      device pixels per logical pixel (2 for a retina-class screenshot)
 */
public record RenderOptions(Color background, Color text, Color accent, float scale) {

    /**
     * @throws IllegalArgumentException if {@code scale} is not positive and finite
     */
    public RenderOptions {
        Objects.requireNonNull(background, "background");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(accent, "accent");
        if (!Float.isFinite(scale) || scale <= 0) {
            throw new IllegalArgumentException("scale must be finite and > 0, got " + scale);
        }
    }

    /** Options whose accent is {@code text} at half strength. */
    public RenderOptions(Color background, Color text, float scale) {
        this(background, text, text.withAlpha(0.5), scale);
    }

    /** Dark text on white, at scale 1. */
    public static RenderOptions light() {
        return new RenderOptions(Color.WHITE, Color.hex(0x111318), 1f);
    }

    /** Light text on near-black, at scale 1. */
    public static RenderOptions dark() {
        return new RenderOptions(Color.hex(0x0B0C10), Color.hex(0xE6E8EE), 1f);
    }

    /** These options at {@code scale} device pixels per logical pixel. */
    public RenderOptions scale(float scale) {
        return new RenderOptions(background, text, accent, scale);
    }

    /** These options with {@code accent} for focus rings and selections. */
    public RenderOptions accent(Color accent) {
        return new RenderOptions(background, text, accent, scale);
    }
}
