package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;

/** Two fingers pinch when their gap changes, and scroll when it does not. */
class PinchesTest {

    @Example
    void fingersMovingApartPinchLargerAndTogetherSmaller() {
        var p = new Pinches();
        p.start(1, 0.4f, 0.5f, 100, 60);
        p.start(2, 0.6f, 0.5f, 100, 60);
        assertThat(p.move(2, 0.6f, 0.5f)).isEmpty(); // the gap as they came down: 20
        assertThat(p.move(2, 0.65f, 0.5f)).hasValueSatisfying(f -> assertThat(f).isCloseTo(1.25f, within()));
        assertThat(p.move(1, 0.45f, 0.5f)).hasValueSatisfying(f -> assertThat(f).isCloseTo(0.8f, within()));
    }

    @Property
    void twoFingersThatKeepTheirGapNeverPinch(@ForAll @FloatRange(min = -0.3f, max = 0.3f) float dx,
                                              @ForAll @FloatRange(min = -0.3f, max = 0.3f) float dy) {
        var p = new Pinches();
        p.start(1, 0.4f, 0.5f, 100, 60);
        p.start(2, 0.6f, 0.5f, 100, 60);
        p.move(1, 0.4f, 0.5f);
        for (int i = 1; i <= 50; i++) { // the pad reports each finger in turn, a little at a time
            float x = dx * i / 50;
            float y = dy * i / 50;
            assertThat(p.move(1, 0.4f + x, 0.5f + y)).isEmpty();
            assertThat(p.move(2, 0.6f + x, 0.5f + y)).isEmpty();
        }
    }

    @Example
    void oneFingerOrThreeNeverPinch() {
        var p = new Pinches();
        p.start(1, 0.4f, 0.5f, 100, 60);
        assertThat(p.move(1, 0.9f, 0.9f)).isEmpty();
        p.start(2, 0.6f, 0.5f, 100, 60);
        p.start(3, 0.1f, 0.1f, 100, 60);
        p.move(2, 0.6f, 0.5f);
        assertThat(p.move(2, 0.9f, 0.5f)).isEmpty();
        p.end(3);
        p.move(2, 0.9f, 0.5f);
        assertThat(p.move(2, 0.9f, 0.2f)).isPresent();
    }

    private static org.assertj.core.data.Offset<Float> within() {
        return org.assertj.core.data.Offset.offset(0.001f);
    }
}
