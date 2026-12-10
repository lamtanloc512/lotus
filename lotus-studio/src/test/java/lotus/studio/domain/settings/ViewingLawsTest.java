package lotus.studio.domain.settings;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Laws of {@link Viewing#zoomed}: the size stays within its bounds; zero gives the default; a step
 * in and a step out come back where the size was not at a bound.
 */
class ViewingLawsTest {

  @Property
  void theSizeStaysWithinItsBounds(
      @ForAll @IntRange(min = -100, max = 100) int size, @ForAll int step) {
    var v = Viewing.DEFAULT.codeSize(size).zoomed(step);
    assertThat(v.codeSize()).isBetween(Viewing.MIN_SIZE, Viewing.MAX_SIZE);
  }

  @Property
  void zeroGivesTheDefault(@ForAll @IntRange(min = 9, max = 32) int size) {
    assertThat(Viewing.DEFAULT.codeSize(size).zoomed(0).codeSize())
        .isEqualTo(Viewing.DEFAULT.codeSize());
  }

  @Property
  void inThenOutComesBack(@ForAll @IntRange(min = 9, max = 31) int size) {
    var v = Viewing.DEFAULT.codeSize(size);
    assertThat(v.zoomed(1).zoomed(-1)).isEqualTo(v);
  }
}
