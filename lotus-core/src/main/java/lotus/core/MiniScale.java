package lotus.core;

/**
 * How an editor's minimap maps to its scroll, as one pure function of the file's length and the editor's
 * height. Positions are in the strip: {@code y} is measured from its top, which is the editor's top.
 *
 * <p>The miniature draws every line {@link Editors#MINI_LINE} tall. A file whose miniature fits the strip is
 * drawn whole from the top. A longer file is shown as a window of the miniature that slides with the editor,
 * so that the window and the editor reach their ends together. The band marks the lines in view, and its top
 * is a linear function of the scroll: this class inverts it, so a press puts the band where it draws it.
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

    /** How far below the band's top a press at {@code y} holds it: where it landed on it, else its middle. */
    float grab(float scroll, float y) {
        return onBand(scroll, y) ? y - bandTop(scroll) : bandHeight() / 2;
    }

    /** The scroll after a press at {@code y}: unchanged on the band, else the band centred on {@code y}. */
    float press(float scroll, float y) {
        return onBand(scroll, y) ? scroll : scrollAt(y, bandHeight() / 2);
    }
}
