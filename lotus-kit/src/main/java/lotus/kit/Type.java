package lotus.kit;

/**
 * The type scale: Tailwind's sizes, each with its line height, as Auvyx UI uses them.
 *
 * <p>Families are not part of the scale: a {@link Theme} names them in its {@link Fonts}.
 */
public enum Type {
    XS(12, 16),
    SM(14, 20),
    BASE(16, 24),
    LG(18, 28),
    XL(20, 28),
    XXL(24, 32),
    XXXL(30, 36);

    private final float size;
    private final float lineHeight;

    Type(float size, float lineHeight) {
        this.size = size;
        this.lineHeight = lineHeight;
    }

    /** The font size in logical pixels. */
    public float size() {
        return size;
    }

    /** The line height as a multiple of the size, as {@code Style.lineHeight} takes it. */
    public float leading() {
        return lineHeight / size;
    }
}
