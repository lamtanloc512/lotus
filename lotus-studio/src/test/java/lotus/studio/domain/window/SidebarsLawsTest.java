package lotus.studio.domain.window;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;
import net.jqwik.api.constraints.IntRange;

/** The laws of {@link Sidebars}. */
class SidebarsLawsTest {

  /**
   * Law: a drag gives a width within the least and the most, or closes the sidebar, and only well
   * below the least.
   */
  @Property
  void aDragGivesAWidthWithinItsBoundsOrClosesWellBelowTheLeast(
      @ForAll @FloatRange(min = -500, max = 2000) float wanted,
      @ForAll @FloatRange(min = -1, max = 3000) float row,
      @ForAll @FloatRange(min = 0, max = 1500) float others) {
    int most = Sidebars.most(Sidebars.MAX, Sidebars.MIN, row, others);
    assertThat(most).isBetween(Sidebars.MIN, Sidebars.MAX);
    var fit = Sidebars.fit(wanted, Sidebars.MIN, most);
    if (fit.isPresent()) {
      assertThat(fit.getAsInt()).isBetween(Sidebars.MIN, most);
    } else {
      assertThat(wanted).isLessThan(Sidebars.MIN * Sidebars.CLOSE_BELOW);
    }
  }

  /** Law: {@code clamp} is within the bounds and leaves a width already there as it is. */
  @Property
  void clampKeepsTheWidthWithinItsBounds(@ForAll int width) {
    int c = Sidebars.clamp(width);
    assertThat(c).isBetween(Sidebars.MIN, Sidebars.MAX);
    assertThat(Sidebars.clamp(c)).isEqualTo(c);
  }

  /** Law: a width within the bounds is given back as it was asked. */
  @Property
  void aWidthWithinTheBoundsIsKept(@ForAll @IntRange(min = 140, max = 520) int width) {
    assertThat(Sidebars.fit(width, Sidebars.MIN, Sidebars.MAX)).hasValue(width);
  }
}
