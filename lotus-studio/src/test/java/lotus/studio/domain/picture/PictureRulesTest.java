package lotus.studio.domain.picture;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.FloatRange;

/** The laws of {@link PictureRules}: how a picture's scale steps and follows a gesture. */
class PictureRulesTest {

  private static final float FIRST = PictureRules.STEPS[0];
  private static final float LAST = PictureRules.STEPS[PictureRules.STEPS.length - 1];

  @Provide
  Arbitrary<Float> steps() {
    Float[] boxed = new Float[PictureRules.STEPS.length];
    for (int i = 0; i < boxed.length; i++) {
      boxed[i] = PictureRules.STEPS[i];
    }
    return Arbitraries.of(boxed);
  }

  /** Law: a step in is larger and a step out smaller, but at the ends; both land on a step. */
  @Property
  void stepsMoveAndLandOnSteps(@ForAll @FloatRange(min = 0.05f, max = 10) float scale) {
    float in = PictureRules.next(scale, 1);
    float out = PictureRules.next(scale, -1);
    assertThat(in > scale || in == LAST).isTrue();
    assertThat(out < scale || out == FIRST).isTrue();
    assertThat(isStep(in) && isStep(out)).isTrue();
  }

  /** Law: from a step, a step out undoes a step in, but at the last. */
  @Property
  void aStepOutUndoesAStepIn(@ForAll("steps") float scale) {
    if (scale != LAST) {
      assertThat(PictureRules.next(PictureRules.next(scale, 1), -1)).isEqualTo(scale);
    }
  }

  /** Law: a gesture never goes past the last step, and at or below fitted it fits. */
  @Property
  void aGestureStaysInBounds(
      @ForAll @FloatRange(min = 0.1f, max = 8) float from,
      @ForAll @FloatRange(min = 0.1f, max = 4) float factor,
      @ForAll @FloatRange(min = 0.1f, max = 1) float fitted) {
    float to = PictureRules.magnified(from, factor, fitted);
    assertThat(to <= LAST).isTrue();
    assertThat(to == PictureRules.FIT || to > fitted).isTrue();
  }

  @Example
  void fromFittedAStepIsItsOwnSize() {
    assertThat(PictureRules.next(PictureRules.FIT, 1)).isEqualTo(1);
    assertThat(PictureRules.next(PictureRules.FIT, -1)).isEqualTo(1);
    assertThat(PictureRules.label(PictureRules.FIT)).isEqualTo("Fit");
    assertThat(PictureRules.label(1.5f)).isEqualTo("150%");
    assertThat(PictureRules.size(812)).isEqualTo("812 bytes");
    assertThat(PictureRules.size(4300)).isEqualTo("4.2 KB");
  }

  private static boolean isStep(float s) {
    for (var step : PictureRules.STEPS) {
      if (step == s) {
        return true;
      }
    }
    return false;
  }
}
