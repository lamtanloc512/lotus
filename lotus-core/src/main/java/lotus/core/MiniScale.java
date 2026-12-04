package lotus.core;

/**
 * How an editor's minimap maps to its scroll, as one pure function of the file's length and the editor's
 * height. Positions are in the strip: {@code y} is measured from its top, which is the editor's top.
 *
 * <p>The miniature draws every line {@link Editors#MINI_LINE} tall. A file whose miniature fits the strip is
 * drawn whole from the top. A longer file is shown as a window of the miniature that slides with the editor,
 * so that the window and the editor reach their ends together. The band marks the lines in view, and its top
 * is a linear function of the scroll: this class inverts it, so a drag moves the band with the pointer. A press off
 * the band goes to the row drawn under the pointer.
 *
 * @param lines      how many lines the file has
 * @param height     the editor's height, which is the strip's
 * @param lineHeight one text line's height in the editor
 */
record MiniScale(int lines, float height, float lineHeight) {

    /** The most the editor scrolls: until its last line sits at the bottom. */
    float max() {
        return Math.max(0, lines * lineHeight - height);
    }

    /** How tall the miniature is. */
    float content() {
        return lines * Editors.MINI_LINE;
    }

    /** How far the miniature is scrolled up when the editor is scrolled by {@code scroll}. */
    float shift(float scroll) {
        float max = max();
        if (content() <= height || max <= 0) {
            return 0;
        }
        return scroll / max * (content() - height);
    }

    /** The band's top, from the strip's top. */
    float bandTop(float scroll) {
        return scroll / lineHeight * Editors.MINI_LINE - shift(scroll);
    }

    /** The band's height: the editor's height in miniature, and never too thin to grab. */
    float bandHeight() {
        return Math.max(Editors.MINI_LINE * 4, height / lineHeight * Editors.MINI_LINE);
    }

    /** How far the band travels from the top of the file to its end. */
    private float travel() {
        return bandTop(max());
    }

    /**
     * The scroll that puts the band's top at {@code y - grab}: the pointer at {@code y} holding the band
     * {@code grab} below its top. Always within {@code [0, max]}; 0 when there is nothing to scroll.
     */
    float scrollAt(float y, float grab) {
        float travel = travel();
        if (travel <= 0) {
            return 0;
        }
        return Math.clamp((y - grab) * max() / travel, 0, max());
    }

    /** Whether a press at {@code y} lands on the band drawn for {@code scroll}. */
    boolean onBand(float scroll, float y) {
        float top = bandTop(scroll);
        return y >= top && y <= top + bandHeight();
    }

    /** The screen row drawn at {@code y} while the editor is scrolled by {@code scroll}, within the file's rows. */
    int rowAt(float scroll, float y) {
        return Math.clamp((int) Math.floor((y + shift(scroll)) / Editors.MINI_LINE), 0, Math.max(0, lines - 1));
    }

    /** The scroll that puts screen row {@code row} in the middle of the editor, as near as the file's ends allow. */
    float centring(int row) {
        return Math.clamp(row * lineHeight + lineHeight / 2 - height / 2, 0, max());
    }

    /**
     * A press held on the minimap: the pointer's {@code y} at the press and the top of the band drawn after it. Held
     * on the band, the pointer keeps its place on it; held off it, the band may be away from the pointer.
     */
    record Hold(float y, float top) {
    }

    /** What a press at {@code y} holds, the editor scrolled by {@code scroll} before it. */
    Hold hold(float scroll, float y) {
        return new Hold(y, bandTop(press(scroll, y)));
    }

    /**
     * The scroll while the pointer, at {@code y} in the strip, drags {@code hold}. Held on the band, the band keeps
     * the pointer where it held it ({@link #scrollAt}). Held off it, the band moves from where the press left it, with
     * no jump, to the file's start as the pointer reaches the strip's top and to its end as it reaches the bottom.
     * Always within {@code [0, max]}.
     */
    float drag(float y, Hold hold) {
        float grab = hold.y() - hold.top();
        if (grab >= 0 && grab <= bandHeight()) {
            return scrollAt(y, grab);
        }
        float travel = travel();
        if (travel <= 0) {
            return 0;
        }
        float at = Math.clamp(y, 0, height);
        float top = at <= hold.y()
                ? (hold.y() <= 0 ? hold.top() : hold.top() * at / hold.y())
                : (hold.y() >= height ? hold.top() : hold.top() + (travel - hold.top()) * (at - hold.y()) / (height - hold.y()));
        return Math.clamp(top * max() / travel, 0, max());
    }

    /**
     * The scroll after a press at {@code y}: unchanged on the band, else the row drawn under the pointer in the middle
     * of the editor. A long file's miniature slides with the editor, so it is the row under the pointer, not the band,
     * that a press follows.
     */
    float press(float scroll, float y) {
        return onBand(scroll, y) ? scroll : centring(rowAt(scroll, y));
    }
}
