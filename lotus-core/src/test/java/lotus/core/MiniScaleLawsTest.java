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

    /** A press anywhere in the drawn miniature leaves the band drawn under the pointer. */
    @Property
    void theBandDrawnForAPressContainsIt(@ForAll @IntRange(min = 1, max = 20_000) int lines,
                                         @ForAll @FloatRange(min = 20, max = 2_000) float height,
                                         @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                         @ForAll @FloatRange(min = 0, max = 1) float from,
                                         @ForAll @FloatRange(min = 0, max = 1) float where) {
        var scale = new MiniScale(lines, height, lineHeight);
        Assume.that(scale.max() > 0);
        float y = where * Math.min(height, scale.content());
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

    /** For a file whose miniature fits the strip, a press centres the band on the pointer, as the click always did. */
    @Property
    void aPressCentresTheBandWhenTheFileFitsTheStrip(@ForAll @IntRange(min = 20, max = 400) int lines,
                                                     @ForAll @FloatRange(min = 8, max = 40) float lineHeight,
                                                     @ForAll @FloatRange(min = 0, max = 1) float where) {
        float height = lines * Editors.MINI_LINE + 200;
        var scale = new MiniScale(lines, height, lineHeight);
        Assume.that(scale.max() > 0 && scale.bandHeight() == height / lineHeight * Editors.MINI_LINE);
        float y = where * height;
        Assume.that(!scale.onBand(0, y));
        float old = Math.clamp(y / Editors.MINI_LINE * lineHeight - height / 2, 0, scale.max());
        assertThat(scale.press(0, y)).isCloseTo(old, org.assertj.core.data.Offset.offset(0.05f));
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
