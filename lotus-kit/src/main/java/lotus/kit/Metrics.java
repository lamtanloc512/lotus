package lotus.kit;

import java.util.Objects;

/**
 * The geometry every control of one {@link Kit.Size} shares: buttons, icon buttons, segments, text inputs, tabs,
 * menu rows and switches all read their height, corner radius, padding, text and icon sizes and the gap between
 * icon and text from here, so a change to a size is one change and a bar that mixes controls lines up.
 *
 * <p>The shape is the file tab's: a quiet rounded pill whose height is about twice its text. Everything derives
 * from the theme: heights, padding and gaps are spacing units, text is the type scale's, the radius is the
 * theme's {@link Theme#radiusMd() md} radius, and all of it is multiplied by the theme's text scale, so the
 * workbench font size setting grows and shrinks the controls with the text.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param height  how tall the control is, in logical pixels
 * @param radius  the corner radius
 * @param padding the space between the control's edge and its content, on each side
 * @param gap     the space between an icon and the text beside it
 * @param icon    the icon's side
 * @param text    the label's font size
 * @param leading the label's line height as a multiple of its font size
 */
public record Metrics(float height, float radius, float padding, float gap, float icon, float text, float leading) {

    /**
     * @throws IllegalArgumentException if a length is negative or not finite, or {@code text} or {@code leading}
     *                                  is not positive
     */
    public Metrics {
        for (var v : new float[] {height, radius, padding, gap, icon, text, leading}) {
            if (!Float.isFinite(v) || v < 0) {
                throw new IllegalArgumentException("a metric must be finite and >= 0, got " + v);
            }
        }
        if (text <= 0 || leading <= 0) {
            throw new IllegalArgumentException("text and leading must be > 0");
        }
    }

    /** The metrics of controls of {@code size} in {@code theme}. */
    public static Metrics of(Theme theme, Kit.Size size) {
        Objects.requireNonNull(theme, "theme");
        Objects.requireNonNull(size, "size");
        float scale = theme.textScale();
        return new Metrics(theme.space(size.height) * scale, theme.radiusMd() * scale, theme.space(size.padding) * scale,
                theme.space(size.gap) * scale, size.icon * scale, theme.size(size.type) * size.ratio,
                size.type.leading());
    }
}
