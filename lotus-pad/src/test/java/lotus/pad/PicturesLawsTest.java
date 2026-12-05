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
}
