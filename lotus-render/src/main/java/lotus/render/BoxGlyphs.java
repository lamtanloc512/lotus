package lotus.render;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.types.Rect;

/**
 * Box drawing (U+2500 to U+257F), block elements (U+2580 to U+259F) and the Powerline separators (U+E0B0 to U+E0B3)
 * drawn as shapes that fill their cell, as terminals draw them: a font's own glyphs stop short of a cell taller than
 * the font, so frames and bars would show gaps between rows. Pure drawing, no state.
 *
 * <p>The lines of the box drawing block are read from the characters' Unicode names ("BOX DRAWINGS DOWN LIGHT AND
 * RIGHT HEAVY"): each of the four arms from the centre is none, light, heavy or double. Dashed lines and diagonals
 * are left to the font.
 */
final class BoxGlyphs {

    private BoxGlyphs() {
    }

    private static final int NONE = 0, LIGHT = 1, HEAVY = 2, DOUBLE = 3;
    private static final int UP = 0, RIGHT = 1, DOWN = 2, LEFT = 3;

    /** Per box drawing character, its arms packed two bits each (up, right, down, left), bit 8 for an arc; -1 if not drawn. */
    private static final int[] ARMS = new int[0x80];

    static {
        for (int i = 0; i < ARMS.length; i++) {
            ARMS[i] = arms(Character.getName(0x2500 + i));
        }
    }

    /** The arms a box drawing character's name says, or -1 for one this class leaves to the font. */
    static int arms(String name) {
        if (name == null || !name.startsWith("BOX DRAWINGS ") || name.contains("DASH") || name.contains("DIAGONAL")) {
            return -1;
        }
        int[] weight = new int[4];
        boolean arc = name.contains(" ARC ");
        int prefix = NONE;
        var pending = new java.util.ArrayList<Integer>();
        for (var word : name.substring("BOX DRAWINGS ".length()).split(" ")) {
            int w = switch (word) {
                case "LIGHT", "SINGLE", "ARC" -> LIGHT;
                case "HEAVY" -> HEAVY;
                case "DOUBLE" -> DOUBLE;
                default -> NONE;
            };
            if (word.equals("ARC")) {
                continue;
            }
            if (w != NONE) {
                if (!pending.isEmpty()) {
                    for (int d : pending) {
                        weight[d] = w;
                    }
                    pending.clear();
                    prefix = NONE;
                } else {
                    prefix = w;
                }
                continue;
            }
            int[] dirs = switch (word) {
                case "UP" -> new int[] {UP};
                case "DOWN" -> new int[] {DOWN};
                case "LEFT" -> new int[] {LEFT};
                case "RIGHT" -> new int[] {RIGHT};
                case "HORIZONTAL" -> new int[] {LEFT, RIGHT};
                case "VERTICAL" -> new int[] {UP, DOWN};
                default -> new int[0];
            };
            for (int d : dirs) {
                if (prefix != NONE) {
                    weight[d] = prefix;
                } else {
                    pending.add(d);
                }
            }
        }
        for (int d : pending) {
            weight[d] = LIGHT;
        }
        if (arc) {
            for (int d = 0; d < 4; d++) {
                weight[d] = weight[d] == NONE ? NONE : LIGHT;
            }
        }
        int packed = 0;
        for (int d = 0; d < 4; d++) {
            packed |= weight[d] << (d * 2);
        }
        return packed == 0 ? -1 : packed | (arc ? 1 << 8 : 0);
    }

    /** Whether {@code cp} is drawn here rather than by a font. */
    static boolean draws(int cp) {
        if (cp >= 0x2500 && cp <= 0x257F) {
            return ARMS[cp - 0x2500] >= 0;
        }
        return cp >= 0x2580 && cp <= 0x259F || cp >= 0xE0B0 && cp <= 0xE0B3;
    }

    /** Draws {@code cp} in the cell at ({@code x}, {@code y}) of {@code w} by {@code h}, in {@code argb}. */
    static void draw(Canvas canvas, int cp, float x, float y, float w, float h, int argb) {
        try (var paint = new Paint().setAntiAlias(false).setColor(argb)) {
            if (cp >= 0x2500 && cp <= 0x257F) {
                lines(canvas, ARMS[cp - 0x2500], x, y, w, h, paint);
            } else if (cp <= 0x259F) {
                block(canvas, cp, x, y, w, h, paint);
            } else {
                powerline(canvas, cp, x, y, w, h, paint);
            }
        }
    }

    private static int arm(int arms, int dir) {
        return arms >> (dir * 2) & 3;
    }

    private static void lines(Canvas canvas, int arms, float x, float y, float w, float h, Paint paint) {
        float t = Math.max(1, Math.round(w / 8));
        float cx = x + Math.round((w - t) / 2);
        float cy = y + Math.round((h - t) / 2);
        if ((arms & 1 << 8) != 0) {
            arc(canvas, arms, x, y, w, h, t, cx + t / 2, cy + t / 2, paint);
            return;
        }
        for (int dir = 0; dir < 4; dir++) {
            int weight = arm(arms, dir);
            if (weight == NONE) {
                continue;
            }
            float th = weight == HEAVY ? t * 2 : t;
            float off = weight == HEAVY ? Math.round(t / 2) : 0;
            boolean vertical = dir == UP || dir == DOWN;
            if (weight == DOUBLE) {
                for (int side = -1; side <= 1; side += 2) {
                    float shift = side * t;
                    segment(canvas, dir, x, y, w, h, cx + (vertical ? shift : 0), cy + (vertical ? 0 : shift), t, 0,
                            paint);
                }
            } else {
                segment(canvas, dir, x, y, w, h, cx, cy, th, off, paint);
            }
        }
    }

    /** One arm from the centre ({@code cx}, {@code cy}: the line's top-left) to the cell's edge. */
    private static void segment(Canvas canvas, int dir, float x, float y, float w, float h, float cx, float cy,
                                float th, float off, Paint paint) {
        Rect r = switch (dir) {
            case UP -> Rect.makeLTRB(cx - off, y, cx - off + th, cy + th - off);
            case DOWN -> Rect.makeLTRB(cx - off, cy - off, cx - off + th, y + h);
            case LEFT -> Rect.makeLTRB(x, cy - off, cx + th - off, cy - off + th);
            default -> Rect.makeLTRB(cx - off, cy - off, x + w, cy - off + th);
        };
        canvas.drawRect(r, paint);
    }

    /** A rounded corner: a quarter circle joining the two arms' edges. */
    private static void arc(Canvas canvas, int arms, float x, float y, float w, float h, float t, float cx, float cy,
                            Paint paint) {
        boolean up = arm(arms, UP) != NONE;
        boolean left = arm(arms, LEFT) != NONE;
        float ex = left ? x : x + w;
        float ey = up ? y : y + h;
        float r = Math.min(Math.abs(ex - cx), Math.abs(ey - cy));
        float sy = up ? -1 : 1;
        float sx = left ? -1 : 1;
        try (var stroke = new Paint().setAntiAlias(true).setColor(paint.getColor()).setMode(PaintMode.STROKE)
                .setStrokeWidth(t); var path = new PathBuilder()) {
            path.moveTo(cx, ey).lineTo(cx, cy + sy * r).quadTo(cx, cy, cx + sx * r, cy).lineTo(ex, cy);
            try (var built = path.build()) {
                canvas.drawPath(built, stroke);
            }
        }
    }

    private static void block(Canvas canvas, int cp, float x, float y, float w, float h, Paint paint) {
        switch (cp) {
            case 0x2580 -> rect(canvas, x, y, w, h / 2, paint);
            case 0x2588 -> rect(canvas, x, y, w, h, paint);
            case 0x2590 -> rect(canvas, x + w / 2, y, w / 2, h, paint);
            case 0x2591, 0x2592, 0x2593 -> {
                int alpha = (paint.getColor() >>> 24) * (cp - 0x2590) / 4;
                paint.setColor(alpha << 24 | paint.getColor() & 0xFFFFFF);
                rect(canvas, x, y, w, h, paint);
            }
            case 0x2594 -> rect(canvas, x, y, w, h / 8, paint);
            case 0x2595 -> rect(canvas, x + w * 7 / 8, y, w / 8, h, paint);
            default -> {
                if (cp >= 0x2581 && cp <= 0x2587) { // lower one eighth to seven eighths
                    float part = h * (cp - 0x2580) / 8;
                    rect(canvas, x, y + h - part, w, part, paint);
                } else if (cp >= 0x2589 && cp <= 0x258F) { // left seven eighths to one eighth
                    rect(canvas, x, y, w * (0x2590 - cp) / 8, h, paint);
                } else {
                    quadrants(canvas, cp, x, y, w, h, paint);
                }
            }
        }
    }

    /** U+2596 to U+259F: which of the four quadrants (top-left, top-right, bottom-left, bottom-right) are filled. */
    private static final int[] QUADRANTS = {0b0010, 0b0001, 0b1000, 0b1011, 0b1001, 0b1110, 0b1101, 0b0100, 0b0110,
            0b0111};

    private static void quadrants(Canvas canvas, int cp, float x, float y, float w, float h, Paint paint) {
        int q = QUADRANTS[cp - 0x2596];
        if ((q & 0b1000) != 0) {
            rect(canvas, x, y, w / 2, h / 2, paint);
        }
        if ((q & 0b0100) != 0) {
            rect(canvas, x + w / 2, y, w / 2, h / 2, paint);
        }
        if ((q & 0b0010) != 0) {
            rect(canvas, x, y + h / 2, w / 2, h / 2, paint);
        }
        if ((q & 0b0001) != 0) {
            rect(canvas, x + w / 2, y + h / 2, w / 2, h / 2, paint);
        }
    }

    private static void rect(Canvas canvas, float x, float y, float w, float h, Paint paint) {
        canvas.drawRect(Rect.makeXYWH(x, y, w, h), paint);
    }

    private static void powerline(Canvas canvas, int cp, float x, float y, float w, float h, Paint paint) {
        boolean right = cp == 0xE0B0 || cp == 0xE0B1;
        boolean solid = cp == 0xE0B0 || cp == 0xE0B2;
        float tipX = right ? x + w : x;
        float baseX = right ? x : x + w;
        try (var path = new PathBuilder()) {
            path.moveTo(baseX, y).lineTo(tipX, y + h / 2).lineTo(baseX, y + h);
            if (solid) {
                path.closePath();
            }
            try (var built = path.build(); var aa = new Paint().setAntiAlias(true).setColor(paint.getColor())
                    .setMode(solid ? PaintMode.FILL : PaintMode.STROKE).setStrokeWidth(Math.max(1, w / 8))) {
                canvas.drawPath(built, aa);
            }
        }
    }
}
