package lotus.api;

/**
 * An sRGB colour with straight (non-premultiplied) alpha, packed as {@code 0xAARRGGBB}.
 *
 * <p>Value type: immutable and thread-safe.
 *
 * @param argb the packed colour
 */
public record Color(int argb) {

    /** Opaque black. */
    public static final Color BLACK = rgb(0, 0, 0);
    /** Opaque white. */
    public static final Color WHITE = rgb(255, 255, 255);
    /** Fully transparent black. */
    public static final Color TRANSPARENT = rgba(0, 0, 0, 0);

    /**
     * An opaque colour.
     *
     * @throws IllegalArgumentException if a channel is outside 0..255
     */
    public static Color rgb(int red, int green, int blue) {
        return rgba(red, green, blue, 255);
    }

    /**
     * A colour with alpha.
     *
     * @throws IllegalArgumentException if a channel is outside 0..255
     */
    public static Color rgba(int red, int green, int blue, int alpha) {
        return new Color(channel("alpha", alpha) << 24
                | channel("red", red) << 16
                | channel("green", green) << 8
                | channel("blue", blue));
    }

    /**
     * An opaque colour from {@code 0xRRGGBB}.
     *
     * @throws IllegalArgumentException if {@code rgb} has bits above the low 24
     */
    public static Color hex(int rgb) {
        if ((rgb & 0xFF00_0000) != 0) {
            throw new IllegalArgumentException("hex colour must be 0xRRGGBB, got 0x" + Integer.toHexString(rgb));
        }
        return new Color(0xFF00_0000 | rgb);
    }

    /**
     * An opaque colour from OKLCH, as CSS {@code oklch(l c h)}: perceptual lightness {@code l} (0..1), chroma
     * {@code c} (0 is grey) and hue {@code h} in degrees. Colours outside sRGB are clipped per channel.
     *
     * @throws IllegalArgumentException if a value is NaN or infinite, or {@code l} is outside 0..1
     */
    public static Color oklch(double l, double c, double h) {
        return oklch(l, c, h, 1);
    }

    /**
     * A colour from OKLCH with {@code alpha} (0..1), as CSS {@code oklch(l c h / alpha)}.
     *
     * @throws IllegalArgumentException if a value is NaN or infinite, or {@code l} or {@code alpha} is outside 0..1
     */
    public static Color oklch(double l, double c, double h, double alpha) {
        if (!Double.isFinite(l) || !Double.isFinite(c) || !Double.isFinite(h) || l < 0 || l > 1 || c < 0) {
            throw new IllegalArgumentException("oklch(" + l + " " + c + " " + h + ") is out of range");
        }
        if (!Double.isFinite(alpha) || alpha < 0 || alpha > 1) {
            throw new IllegalArgumentException("alpha must be 0..1, got " + alpha);
        }
        double a = c * Math.cos(Math.toRadians(h));
        double b = c * Math.sin(Math.toRadians(h));
        // OKLab -> LMS (cubed) -> linear sRGB, Björn Ottosson's matrices
        double lp = l + 0.3963377774 * a + 0.2158037573 * b;
        double mp = l - 0.1055613458 * a - 0.0638541728 * b;
        double sp = l - 0.0894841775 * a - 1.2914855480 * b;
        double l3 = lp * lp * lp, m3 = mp * mp * mp, s3 = sp * sp * sp;
        double r = 4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3;
        double g = -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3;
        double bl = -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3;
        return rgba(srgb(r), srgb(g), srgb(bl), (int) Math.round(alpha * 255));
    }

    /** This colour with its alpha replaced by {@code alpha} (0..1), as CSS {@code color-mix(... transparent)}. */
    public Color withAlpha(double alpha) {
        if (!Double.isFinite(alpha) || alpha < 0 || alpha > 1) {
            throw new IllegalArgumentException("alpha must be 0..1, got " + alpha);
        }
        return new Color(((int) Math.round(alpha * 255) << 24) | (argb & 0xFF_FFFF));
    }

    /** The red channel, 0..255. */
    public int red() {
        return (argb >>> 16) & 0xFF;
    }

    /** The green channel, 0..255. */
    public int green() {
        return (argb >>> 8) & 0xFF;
    }

    /** The blue channel, 0..255. */
    public int blue() {
        return argb & 0xFF;
    }

    /** The alpha channel, 0..255. */
    public int alpha() {
        return argb >>> 24;
    }

    @Override
    public String toString() {
        return String.format("Color[#%08X]", argb);
    }

    /** Linear-light channel to an 8-bit sRGB channel, clipped to 0..255. */
    private static int srgb(double linear) {
        double v = linear <= 0.0031308 ? 12.92 * linear : 1.055 * Math.pow(linear, 1 / 2.4) - 0.055;
        return (int) Math.round(Math.min(1, Math.max(0, v)) * 255);
    }

    private static int channel(String name, int value) {
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException(name + " must be 0..255, got " + value);
        }
        return value;
    }
}
