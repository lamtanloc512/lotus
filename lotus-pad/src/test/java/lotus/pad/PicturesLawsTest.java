package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The scales a picture's zoom steps through. */
class PicturesLawsTest {

    private static final float MIN = Pictures.STEPS[0];
    private static final float MAX = Pictures.STEPS[Pictures.STEPS.length - 1];

    @Provide
    Arbitrary<Float> scales() {
        return Arbitraries.oneOf(Arbitraries.of(Pictures.FIT), Arbitraries.floats().between(0.05f, 10f),
                Arbitraries.of(Pictures.STEPS[0], Pictures.STEPS[7], MAX));
    }

    @Property
    void aStepLandsOnAScaleOfTheSteps(@ForAll("scales") float scale, @ForAll boolean in) {
        float next = Pictures.next(scale, in ? 1 : -1);
        boolean listed = false;
        for (var s : Pictures.STEPS) {
            listed |= s == next;
        }
        assertThat(listed).isTrue();
    }

    @Property
    void aStepInIsLargerAndAStepOutSmallerButAtTheEnds(@ForAll("scales") float scale) {
        if (scale == Pictures.FIT) {
            assertThat(Pictures.next(scale, 1)).isEqualTo(1f);
            assertThat(Pictures.next(scale, -1)).isEqualTo(1f);
            return;
        }
        float in = Pictures.next(scale, 1);
        float out = Pictures.next(scale, -1);
        assertThat(in > scale || in == MAX).isTrue();
        assertThat(out < scale || out == MIN).isTrue();
    }

    @Property
    void aStepOutUndoesAStepIn(@ForAll("steps") float step) {
        if (step < MAX) {
            assertThat(Pictures.next(Pictures.next(step, 1), -1)).isEqualTo(step);
        }
        if (step > MIN) {
            assertThat(Pictures.next(Pictures.next(step, -1), 1)).isEqualTo(step);
        }
    }

    @Provide
    Arbitrary<Float> steps() {
        var boxed = new Float[Pictures.STEPS.length];
        for (int i = 0; i < boxed.length; i++) {
            boxed[i] = Pictures.STEPS[i];
        }
        return Arbitraries.of(boxed);
    }

    @Property
    void theLabelIsFitOrAPercentage(@ForAll("steps") float step) {
        assertThat(Pictures.label(Pictures.FIT)).isEqualTo("Fit");
        assertThat(Pictures.label(step)).isEqualTo(Math.round(step * 100) + "%");
    }

    @Property
    void aGestureGrowsByItsFactorBetweenFittedAndTheLargest(@ForAll @net.jqwik.api.constraints.FloatRange(min = 0.1f, max = 8f) float from,
                                                            @ForAll @net.jqwik.api.constraints.FloatRange(min = 0.5f, max = 2f) float factor,
                                                            @ForAll @net.jqwik.api.constraints.FloatRange(min = 0.1f, max = 1f) float fitted) {
        float to = Pictures.magnified(from, factor, fitted);
        if (from * factor <= fitted) {
            assertThat(to).isEqualTo(Pictures.FIT);
        } else {
            assertThat(to).isEqualTo(Math.min(from * factor, MAX)).isGreaterThan(fitted);
        }
    }

    @Property
    void aGestureAndItsInverseComeBack(@ForAll @net.jqwik.api.constraints.FloatRange(min = 1f, max = 4f) float from,
                                       @ForAll @net.jqwik.api.constraints.FloatRange(min = 0.8f, max = 1.25f) float factor) {
        float there = Pictures.magnified(from, factor, 0.5f);
        assertThat(Pictures.magnified(there, 1 / factor, 0.5f)).isCloseTo(from, org.assertj.core.data.Offset.offset(1e-4f));
    }

    @Property
    void aFittedScaleNeverPassesItsOwnSize(@ForAll @net.jqwik.api.constraints.FloatRange(min = 1, max = 5000) float w,
                                           @ForAll @net.jqwik.api.constraints.FloatRange(min = 1, max = 5000) float h,
                                           @ForAll @net.jqwik.api.constraints.FloatRange(min = 1, max = 3000) float rw,
                                           @ForAll @net.jqwik.api.constraints.FloatRange(min = 1, max = 3000) float rh) {
        float f = Pictures.fitted(w, h, rw, rh);
        assertThat(f).isBetween(MIN, 1f);
        if (f > MIN) {
            assertThat(w * f).isLessThanOrEqualTo(rw + 0.01f);
            assertThat(h * f).isLessThanOrEqualTo(rh + 0.01f);
        }
    }
}
