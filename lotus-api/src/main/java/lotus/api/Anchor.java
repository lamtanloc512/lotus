package lotus.api;

/**
 * Where a menu or popover opens: a point (where a right click happened, or the top-left corner of the button
 * that was pressed) and the size of what was pressed, in logical pixels from the window's top-left corner,
 * with the window's size, so a menu near an edge can open the other way.
 *
 * <p>Value type: immutable.
 *
 * @param x       the point's distance from the window's left edge
 * @param y       the point's distance from the window's top edge
 * @param width   the window's width
 * @param height  the window's height
 * @param spanX   the width of what was pressed (0 for a point)
 * @param spanY   the height of what was pressed (0 for a point)
 */
public record Anchor(float x, float y, float width, float height, float spanX, float spanY) {

    /** A point, such as a right click. */
    public Anchor(float x, float y, float width, float height) {
        this(x, y, width, height, 0, 0);
    }

    /** How far from a pointer a menu's corner lies, so the first row is not under it: a pixel or two. */
    public static final float POINTER_GAP = 2;

    /** How far below or above a pressed button a menu hangs. */
    public static final float BUTTON_GAP = 4;

    /**
     * The least room a menu is squeezed into (and scrolls in) when it fits neither below nor above the anchor; with
     * less it slides along the window instead.
     */
    public static final float LEAST_ROOM = 120;

    /**
     * Where a panel opened at this anchor goes.
     *
     * @param left    the panel's left edge
     * @param top     the panel's top edge
     * @param width   the panel's width
     * @param height  the panel's height: the height asked for, or less when it fits neither above nor below and so
     *                scrolls inside what room there is
     * @param originX where the anchor is across the panel, 0 (its left edge) to 1 (its right edge): what it grows from
     * @param originY where the anchor is down the panel, 0 (its top edge) to 1 (its bottom edge)
     */
    public record Placement(float left, float top, float width, float height, float originX, float originY) {
    }

    /**
     * Where a panel {@code w} by {@code h} opens, as macOS places a menu. For a point (a right click) the panel's
     * top-left corner is {@link #POINTER_GAP} from it; with no room to the right it flips to the left of the point
     * (its top-right corner there), and with no room below it opens upward (its bottom-left corner there). For a
     * pressed button it hangs below the button ({@link #BUTTON_GAP} off) aligned with its left edge, or its right
     * edge when there is no room, or above it when there is none below. It keeps {@code margin} from the window's
     * edges whenever the window holds it. A panel that fits neither below nor above gets the larger room as its
     * height (it scrolls inside), unless that room is under {@link #LEAST_ROOM}, when it slides along the window.
     *
     * <p>Laws: it lies inside the window, {@code margin} from its edges, whenever the window holds it; its corner is
     * at the anchor whenever the panel fits that way; it flips only when it does not fit unflipped.
     */
    public Placement placement(float w, float h, float margin) {
        boolean point = spanX == 0 && spanY == 0;
        float gapX = point ? POINTER_GAP : 0;
        float gapY = point ? POINTER_GAP : BUTTON_GAP;
        // across: right of the point (or aligned with the button's left edge) if it fits, else the other side
        float rightLeft = x + gapX;
        float otherLeft = point ? x - gapX - w : x + spanX - w;
        boolean unflipped = rightLeft + w + margin <= width;
        boolean flipped = !unflipped && otherLeft >= margin;
        float left = unflipped ? Math.max(margin, rightLeft) : flipped ? otherLeft : rightLeft;
        left = Math.max(margin, Math.min(left, width - w - margin));
        float attachX = flipped ? (point ? x : x + spanX) : x;
        // down: below the anchor if it fits, else above it, else the larger room, scrolling
        float below = Math.max(margin, y + spanY + gapY);
        float roomBelow = height - margin - below;
        float roomAbove = y - gapY - margin;
        float room = height - 2 * margin;
        float top;
        float used = h;
        boolean down = true;
        if (h > room) { // taller than the window: it fills the window and scrolls
            used = Math.max(0, room);
            top = margin;
            down = y <= margin + room / 2;
        } else if (roomBelow >= h) {
            top = below;
        } else if (roomAbove >= h) {
            top = y - gapY - h;
            down = false;
        } else if (Math.max(roomBelow, roomAbove) < Math.min(h, LEAST_ROOM)) {
            top = Math.max(margin, Math.min(below, height - h - margin)); // slides: no side has room worth scrolling in
        } else if (roomBelow >= roomAbove) {
            used = Math.max(0, roomBelow);
            top = below;
        } else {
            used = Math.max(0, roomAbove);
            top = y - gapY - used;
            down = false;
        }
        top = Math.max(margin, Math.min(top, height - margin - used)); // a pointer in the margin leaves it there
        float attachY = down ? y + spanY : y;
        float ox = w <= 0 ? 0 : Math.max(0, Math.min(1, (attachX - left) / w));
        float oy = used <= 0 ? 0 : Math.max(0, Math.min(1, (attachY - top) / used));
        return new Placement(left, top, w, used, ox, oy);
    }

    /** The larger of the room below and the room above this anchor, {@code margin} from the window's edges. */
    public float room(float margin) {
        boolean point = spanX == 0 && spanY == 0;
        float gapY = point ? POINTER_GAP : BUTTON_GAP;
        return Math.max(0, Math.max(height - margin - (y + spanY + gapY), y - gapY - margin));
    }

    /**
     * Where a box {@code w} by {@code h} opens: its left and top edges, from {@link #placement}.
     *
     * @return the box's left and top edges
     */
    public float[] place(float w, float h, float margin) {
        var p = placement(w, h, margin);
        return new float[] {p.left(), p.top()};
    }
}
