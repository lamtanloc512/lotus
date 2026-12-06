package lotus.core.vt;

/** How many terminal cells a code point takes: 0 (combining), 1, or 2 (East Asian wide, emoji). Pure. */
public final class Widths {

    private Widths() {
    }

    private static final int[] WIDE = {
        0x1100, 0x115F, 0x2E80, 0x303E, 0x3041, 0x33FF, 0x3400, 0x4DBF, 0x4E00, 0xA4CF, 0xA960, 0xA97F,
        0xAC00, 0xD7A3, 0xF900, 0xFAFF, 0xFE10, 0xFE19, 0xFE30, 0xFE6F, 0xFF00, 0xFF60, 0xFFE0, 0xFFE6,
        0x16FE0, 0x16FE4, 0x17000, 0x18AFF, 0x1B000, 0x1B2FF, 0x20000, 0x2FFFD, 0x30000, 0x3FFFD,
    };

    /** The cells code point {@code cp} takes: 0, 1 or 2. */
    public static int of(int cp) {
        if (cp < 0x300) {
            return 1;
        }
        if (isZero(cp)) {
            return 0;
        }
        if (cp >= 0x1100 && isWide(cp)) {
            return 2;
        }
        return 1;
    }

    private static boolean isZero(int cp) {
        return switch (Character.getType(cp)) {
            case Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT -> true;
            default -> false;
        };
    }

    private static boolean isWide(int cp) {
        int lo = 0;
        int hi = WIDE.length / 2 - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (cp < WIDE[mid * 2]) {
                hi = mid - 1;
            } else if (cp > WIDE[mid * 2 + 1]) {
                lo = mid + 1;
            } else {
                return true;
            }
        }
        return cp >= 0x2300 && Character.isEmojiPresentation(cp);
    }
}
