package lotus.core.vt;

/**
 * What a cell looks like besides its text: foreground, background and eight on/off flags, packed in one
 * {@code long} so a row of cells is a flat array and equality is a single comparison. A value.
 *
 * <p>Layout: bits 0-7 flags, bits 8-33 foreground (see {@link Color#pack}), bits 34-59 background.
 */
public record Attrs(long bits) {

    /** Default colours, no flags. */
    public static final Attrs PLAIN = new Attrs(0);

    static final int BOLD = 1, FAINT = 2, ITALIC = 4, UNDERLINE = 8, BLINK = 16, INVERSE = 32, INVISIBLE = 64,
            STRIKE = 128;
    private static final long FLAGS = 0xFF;
    private static final long COLOUR = (1L << 26) - 1;

    public Color fg() {
        return Color.unpack(fgBits(bits));
    }

    public Color bg() {
        return Color.unpack(bgBits(bits));
    }

    public boolean bold() {
        return (bits & BOLD) != 0;
    }

    public boolean faint() {
        return (bits & FAINT) != 0;
    }

    public boolean italic() {
        return (bits & ITALIC) != 0;
    }

    public boolean underline() {
        return (bits & UNDERLINE) != 0;
    }

    public boolean blink() {
        return (bits & BLINK) != 0;
    }

    public boolean inverse() {
        return (bits & INVERSE) != 0;
    }

    public boolean invisible() {
        return (bits & INVISIBLE) != 0;
    }

    public boolean strike() {
        return (bits & STRIKE) != 0;
    }

    public Attrs withFg(Color c) {
        return new Attrs(setFg(bits, Color.pack(c)));
    }

    public Attrs withBg(Color c) {
        return new Attrs(setBg(bits, Color.pack(c)));
    }

    static int fgBits(long a) {
        return (int) (a >>> 8 & COLOUR);
    }

    static int bgBits(long a) {
        return (int) (a >>> 34 & COLOUR);
    }

    static long setFg(long a, int packed) {
        return a & ~(COLOUR << 8) | (long) packed << 8;
    }

    static long setBg(long a, int packed) {
        return a & ~(COLOUR << 34) | (long) packed << 34;
    }

    static long setFlag(long a, int flag, boolean on) {
        return on ? a | flag : a & ~(long) flag;
    }

    /** What an erase leaves behind: the pen's background (back-colour erase) and nothing else. */
    static long erased(long pen) {
        return pen & (COLOUR << 34);
    }

    static long flags(long a) {
        return a & FLAGS;
    }
}
