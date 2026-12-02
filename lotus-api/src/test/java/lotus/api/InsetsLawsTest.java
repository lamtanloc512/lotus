package lotus.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class InsetsLawsTest {

    @Provide
    Arbitrary<Insets> gridInsets() {
        return Gen.insets(Gen.gridEdges());
    }

    /** Raw floats: snapping on construction must still make the laws exact. */
    @Provide
    Arbitrary<Insets> anyInsets() {
        return Gen.insets(Gen.anyEdges());
    }

    @Property
    void combineIsAssociativeOnTheGrid(@ForAll("gridInsets") Insets a, @ForAll("gridInsets") Insets b,
                                      @ForAll("gridInsets") Insets c) {
        assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
    }

    @Property
    void combineIsAssociativeForAnyInput(@ForAll("anyInsets") Insets a, @ForAll("anyInsets") Insets b,
                                        @ForAll("anyInsets") Insets c) {
        assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
    }

    @Property
    void zeroIsTheIdentity(@ForAll("anyInsets") Insets a) {
        assertThat(Insets.ZERO.combine(a)).isEqualTo(a);
        assertThat(a.combine(Insets.ZERO)).isEqualTo(a);
    }

    @Property
    void edgesLandOnTheGridWithinTheCap(@ForAll("anyInsets") Insets a) {
        for (float edge : new float[] {a.top(), a.right(), a.bottom(), a.left()}) {
            assertThat(edge).isBetween(0f, Insets.MAX);
            assertThat(edge * 64f).isEqualTo((float) Math.rint(edge * 64f));
        }
    }

    @Example
    void plainFloatSumsAreNotAssociativeWhichIsWhySnappingExists() {
        float big = 16_777_216f, one = 1f; // 2^24: the next float up is 2^24 + 2
        assertThat((big + one) + one).isNotEqualTo(big + (one + one));
        float a = 0.1f, b = 0.2f, c = 0.3f;
        var snapped = Insets.all(a).combine(Insets.all(b)).combine(Insets.all(c));
        assertThat(snapped).isEqualTo(Insets.all(a).combine(Insets.all(b).combine(Insets.all(c))));
    }

    @Example
    void rejectsNegativeAndNonFiniteEdges() {
        assertThatThrownBy(() -> Insets.all(-1)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("top");
        assertThatThrownBy(() -> Insets.of(0, Float.NaN, 0, 0)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("right");
        assertThatThrownBy(() -> Insets.of(0, 0, Float.POSITIVE_INFINITY, 0))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("bottom");
    }

    @Example
    void negativeZeroBecomesZero() {
        assertThat(Insets.all(-0f)).isEqualTo(Insets.ZERO);
    }

    @Example
    void symmetricAndSums() {
        var i = Insets.symmetric(4, 10);
        assertThat(i).isEqualTo(Insets.of(4, 10, 4, 10));
        assertThat(i.horizontal()).isEqualTo(20f);
        assertThat(i.vertical()).isEqualTo(8f);
    }
}
