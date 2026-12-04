package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Assume;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;
import net.jqwik.api.constraints.IntRange;

/** The minimap's one mapping between the pointer and the scroll, which the click, the drag and the band share. */
class MiniScaleLawsTest {

    private static final float EPS = 0.01f;

    /** Whatever the file, the editor and the pointer, the scroll stays within the file. */
    @Property
    void theScrollIsAlwaysInRange(@ForAll @IntRange(min = 1, max = 20_000) int lines,
                                  @ForAll @FloatRange(min = 20, max = 2_000) float height,
                                  @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                  @ForAll @FloatRange(min = -5_000, max = 5_000) float y,
                                  @ForAll @FloatRange(min = 0, max = 1) float held) {
        var scale = new MiniScale(lines, height, lineHeight);
        float s = scale.scrollAt(y, held * scale.bandHeight());
        assertThat(s).isBetween(0f, scale.max());
        assertThat(scale.press(0, y)).isBetween(0f, scale.max());
    }

    /** Dragging the band by d and back by d returns to the start, when neither end was reached. */
    @Property
    void draggingThereAndBackReturns(@ForAll @IntRange(min = 1, max = 20_000) int lines,
                                     @ForAll @FloatRange(min = 20, max = 2_000) float height,
                                     @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                     @ForAll @FloatRange(min = 0, max = 1) float at,
                                     @ForAll @FloatRange(min = 0, max = 1) float held,
                                     @ForAll @FloatRange(min = -500, max = 500) float d) {
        var scale = new MiniScale(lines, height, lineHeight);
        Assume.that(scale.max() > 0);
        float start = at * scale.max();
        float grab = held * scale.bandHeight();
        float y = scale.bandTop(start) + grab;
        float there = scale.scrollAt(y + d, grab);
        Assume.that(there > 0 && there < scale.max());
        float pixel = scale.max() / scale.bandTop(scale.max()); // the scroll one pixel of the strip stands for
        assertThat(scale.scrollAt(y, grab)).isCloseTo(start, org.assertj.core.data.Offset.offset(0.05f * pixel));
    }

    /**
     * A press off the band, anywhere in the drawn miniature, brings the row drawn under the pointer into the middle of
     * the editor, or as near as the file's ends allow: that row is in view after it, for a file of any length.
     */
    @Property
    void aPressGoesToTheRowDrawnUnderThePointer(@ForAll @IntRange(min = 1, max = 20_000) int lines,
                                                @ForAll @FloatRange(min = 20, max = 2_000) float height,
                                                @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                                @ForAll @FloatRange(min = 0, max = 1) float from,
                                                @ForAll @FloatRange(min = 0, max = 1) float where) {
        var scale = new MiniScale(lines, height, lineHeight);
        Assume.that(scale.max() > 0);
        float scroll = from * scale.max();
        float y = where * Math.min(height, scale.content()) * 0.999f;
        Assume.that(!scale.onBand(scroll, y));
        int row = (int) Math.floor((y + scale.shift(scroll)) / Editors.MINI_LINE);
        assertThat(scale.rowAt(scroll, y)).isEqualTo(row);
        float s = scale.press(scroll, y);
        assertThat(s).isEqualTo(Math.clamp(row * lineHeight + lineHeight / 2 - height / 2, 0, scale.max()));
        if (height >= lineHeight) {
            assertThat(row * lineHeight).isGreaterThanOrEqualTo(s - EPS);
            assertThat((row + 1) * lineHeight).isLessThanOrEqualTo(s + height + 0.1f);
        }
    }

    /** A drag that follows a press starts from the scroll the press gave: the pointer not moved, nothing moves. */
    @Property
    void aDragAfterAPressStartsWhereThePressLeftIt(@ForAll @IntRange(min = 1, max = 20_000) int lines,
                                                   @ForAll @FloatRange(min = 20, max = 2_000) float height,
                                                   @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                                   @ForAll @FloatRange(min = 0, max = 1) float from,
                                                   @ForAll @FloatRange(min = 0, max = 1) float where) {
        var scale = new MiniScale(lines, height, lineHeight);
        Assume.that(scale.max() > 0);
        float scroll = from * scale.max();
        float y = where * Math.min(height, scale.content());
        float s = scale.press(scroll, y);
        Assume.that(s > 0 && s < scale.max());
        float pixel = scale.max() / scale.bandTop(scale.max());
        assertThat(scale.drag(y, scale.hold(scroll, y))).isCloseTo(s, org.assertj.core.data.Offset.offset(0.05f * pixel + 0.01f));
    }

    /**
     * Whatever a press held, the drag that follows stays within the file, never moves against the pointer, and reaches
     * the file's start at the strip's top and its end at its bottom.
     */
    @Property
    void aDragReachesBothEndsAndFollowsThePointersWay(@ForAll @IntRange(min = 1, max = 20_000) int lines,
                                                      @ForAll @FloatRange(min = 20, max = 2_000) float height,
                                                      @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                                      @ForAll @FloatRange(min = 0, max = 1) float from,
                                                      @ForAll @FloatRange(min = 0, max = 1) float where,
                                                      @ForAll @FloatRange(min = 0, max = 1) float a,
                                                      @ForAll @FloatRange(min = 0, max = 1) float b) {
        var scale = new MiniScale(lines, height, lineHeight);
        Assume.that(scale.max() > 0);
        var hold = scale.hold(from * scale.max(), where * Math.min(height, scale.content()));
        float lo = Math.min(a, b) * height;
        float hi = Math.max(a, b) * height;
        assertThat(scale.drag(lo, hold)).isBetween(0f, scale.max());
        assertThat(scale.drag(hi, hold)).isGreaterThanOrEqualTo(scale.drag(lo, hold) - 0.01f);
        if (hold.y() > 0) {
            assertThat(scale.drag(-10, hold)).isZero();
        }
        if (hold.y() < height) {
            assertThat(scale.drag(height + 10, hold)).isCloseTo(scale.max(), org.assertj.core.data.Offset.offset(scale.max() * 1e-4f));
        }
    }

    /** When the whole miniature fits the strip, the band drawn after a press holds the pointer. */
    @Property
    void theBandDrawnForAPressContainsItWhenTheFileFitsTheStrip(@ForAll @IntRange(min = 20, max = 400) int lines,
                                                               @ForAll @FloatRange(min = 0, max = 400) float extra,
                                                               @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                                               @ForAll @FloatRange(min = 0, max = 1) float from,
                                                               @ForAll @FloatRange(min = 0, max = 1) float where) {
        float height = lines * Editors.MINI_LINE + extra;
        var scale = new MiniScale(lines, height, lineHeight);
        Assume.that(scale.max() > 0 && scale.bandHeight() == height / lineHeight * Editors.MINI_LINE);
        float y = where * scale.content() * 0.999f;
        float s = scale.press(from * scale.max(), y);
        float top = scale.bandTop(s);
        assertThat(y).isBetween(top - EPS, top + scale.bandHeight() + EPS);
    }

    /** A press on the band, with no movement after it, leaves the scroll as it was. */
    @Property
    void aPressOnTheBandChangesNothing(@ForAll @IntRange(min = 1, max = 20_000) int lines,
                                       @ForAll @FloatRange(min = 20, max = 2_000) float height,
                                       @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                       @ForAll @FloatRange(min = 0, max = 1) float at,
                                       @ForAll @FloatRange(min = 0, max = 1) float within) {
        var scale = new MiniScale(lines, height, lineHeight);
        float s = at * scale.max();
        float y = scale.bandTop(s) + within * scale.bandHeight();
        assertThat(scale.press(s, y)).isEqualTo(s);
    }

    /** A file that fits in the editor has nothing to scroll: no press or drag moves it. */
    @Property
    void aShortFileDoesNotScroll(@ForAll @IntRange(min = 1, max = 100) int lines,
                                 @ForAll @FloatRange(min = 20, max = 2_000) float extra,
                                 @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                 @ForAll @FloatRange(min = -500, max = 3_000) float y,
                                 @ForAll @FloatRange(min = 0, max = 1) float held) {
        var scale = new MiniScale(lines, lines * lineHeight + extra, lineHeight);
        assertThat(scale.max()).isZero();
        assertThat(scale.press(0, y)).isZero();
        assertThat(scale.scrollAt(y, held * scale.bandHeight())).isZero();
    }

    /** For a file whose miniature fits the strip, a press centres the band on the pointer, within half a row. */
    @Property
    void aPressCentresTheBandWhenTheFileFitsTheStrip(@ForAll @IntRange(min = 20, max = 400) int lines,
                                                     @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                                     @ForAll @FloatRange(min = 0, max = 1) float where) {
        float height = lines * Editors.MINI_LINE + 200;
        var scale = new MiniScale(lines, height, lineHeight);
        Assume.that(scale.max() > 0 && scale.bandHeight() == height / lineHeight * Editors.MINI_LINE);
        float y = where * scale.content() * 0.999f;
        Assume.that(!scale.onBand(0, y));
        float centred = Math.clamp(y / Editors.MINI_LINE * lineHeight - height / 2, 0, scale.max());
        assertThat(scale.press(0, y)).isCloseTo(centred, org.assertj.core.data.Offset.offset(lineHeight / 2 + 0.05f));
    }

    /** The miniature's window and the band both reach the bottom with the editor, for a file of any length. */
    @Property
    void theBandReachesTheBottomWithTheEditor(@ForAll @IntRange(min = 1, max = 20_000) int lines,
                                              @ForAll @FloatRange(min = 20, max = 2_000) float height,
                                              @ForAll @FloatRange(min = 8, max = 40) float lineHeight) {
        var scale = new MiniScale(lines, height, lineHeight);
        Assume.that(scale.max() > 0);
        float bottom = scale.bandTop(scale.max()) + scale.bandHeight();
        assertThat(bottom).isGreaterThanOrEqualTo(Math.min(height, scale.content()) - EPS);
        assertThat(scale.bandTop(0)).isZero();
    }
}
