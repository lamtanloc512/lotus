package lotus.core.vt;

/**
 * A colour a program asks for: the terminal's default, one of the 256 palette entries (0 to 15 are the
 * ANSI colours, 16 to 231 the 6x6x6 cube, 232 to 255 the greys), or a true colour. The palette's RGB
 * values belong to the theme, not to this module. A value.
 */
public sealed interface Color {

    /** The terminal's own foreground or background. */
    Color DEFAULT = new Default();

    /** The terminal's default colour (SGR 39 and 49). */
    record Default() implements Color {
    }

    /** A palette entry, 0 to 255. */
    record Indexed(int index) implements Color {
        public Indexed {
            if (index < 0 || index > 255) {
                throw new IllegalArgumentException("palette index " + index);
            }
        }
    }

    /** A true colour, {@code 0xRRGGBB}. */
    record Rgb(int rgb) implements Color {
        public Rgb {
            if ((rgb & 0xFF000000) != 0) {
                throw new IllegalArgumentException("rgb " + rgb);
            }
        }
    }

    /** The 26-bit form used inside {@link Attrs}: 0 is default, kind in bits 24-25, payload below. */
    static int pack(Color c) {
        return switch (c) {
            case Default _ -> 0;
            case Indexed(var i) -> 1 << 24 | i;
            case Rgb(var rgb) -> 2 << 24 | rgb;
        };
    }

    /** The inverse of {@link #pack}; an unknown kind reads as the default. */
    static Color unpack(int packed) {
        return switch (packed >>> 24) {
            case 1 -> new Indexed(packed & 0xFF);
            case 2 -> new Rgb(packed & 0xFFFFFF);
            default -> DEFAULT;
        };
    }
}
