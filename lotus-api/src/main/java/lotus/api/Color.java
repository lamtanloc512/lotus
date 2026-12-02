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

    private static int channel(String name, int value) {
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException(name + " must be 0..255, got " + value);
        }
        return value;
    }
}
