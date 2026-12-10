package lotus.pad.agent;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;

/** The laws of the age the sidebar shows beside a session ({@link SessionList#age}). */
class SessionAgeLawsTest {

  static final long NOW = 1_764_759_071_000L;

  private static final long HUNDRED_YEARS = 100L * 365 * 86_400_000L;

  /** The furthest back a time goes here: from {@link #NOW} to 1970. */
  private static final long BACK = 50L * 365 * 86_400_000L;

  private static final long[] UNIT_SECONDS = {
    60, 3_600, 86_400, 7 * 86_400L, 30 * 86_400L, 365 * 86_400L
  };

  /** The unit's rank of an age, -1 for "now". */
  private static int unit(String age) {
    if (age.equals("now")) {
      return -1;
    }
    var unit = age.replaceAll("^\\d+", "");
    assertThat(SessionList.UNITS).contains(unit);
    return SessionList.UNITS.indexOf(unit);
  }

  private static long number(String age) {
    return Long.parseLong(age.replaceAll("\\D+$", ""));
  }

  @Property
  void anAgeIsShortAndCounted(@ForAll @LongRange(min = 0, max = BACK) long ago) {
    var age = SessionList.age(NOW, NOW - ago);
    assertThat(age).isNotEmpty().hasSizeLessThanOrEqualTo(5);
    if (ago < 60_000) {
      assertThat(age).isEqualTo("now");
    } else {
      int unit = unit(age);
      long n = number(age);
      assertThat(n).isGreaterThanOrEqualTo(1);
      if (unit + 1 < UNIT_SECONDS.length) {
        assertThat(n).isLessThan(UNIT_SECONDS[unit + 1] / UNIT_SECONDS[unit] + 1);
      }
      assertThat(n).isEqualTo(ago / 1000 / UNIT_SECONDS[unit]);
    }
  }

  @Property
  void anOlderTimeNeverReadsYounger(
      @ForAll @LongRange(min = 0, max = BACK) long a,
      @ForAll @LongRange(min = 0, max = BACK) long b) {
    long younger = Math.min(a, b);
    long older = Math.max(a, b);
    var y = SessionList.age(NOW, NOW - younger);
    var o = SessionList.age(NOW, NOW - older);
    assertThat(unit(o)).isGreaterThanOrEqualTo(unit(y));
    if (unit(o) == unit(y) && unit(o) >= 0) {
      assertThat(number(o)).isGreaterThanOrEqualTo(number(y));
    }
  }

  @Property
  void aTimeAfterNowIsNow(@ForAll @LongRange(min = 1, max = HUNDRED_YEARS) long ahead) {
    assertThat(SessionList.age(NOW, NOW + ahead)).isEqualTo("now");
  }

  @Property
  void anUnknownTimeSaysNothing(@ForAll @LongRange(min = -1_000, max = 0) long never) {
    assertThat(SessionList.age(NOW, never)).isEmpty();
    assertThat(SessionList.age(never, NOW)).isEmpty();
  }

  @Example
  void theShortForms() {
    long s = 1000;
    assertThat(SessionList.age(NOW, NOW - 59 * s)).isEqualTo("now");
    assertThat(SessionList.age(NOW, NOW - 60 * s)).isEqualTo("1min");
    assertThat(SessionList.age(NOW, NOW - 59 * 60 * s)).isEqualTo("59min");
    assertThat(SessionList.age(NOW, NOW - 3 * 3_600 * s)).isEqualTo("3h");
    assertThat(SessionList.age(NOW, NOW - 2 * 86_400 * s)).isEqualTo("2d");
    assertThat(SessionList.age(NOW, NOW - 15 * 86_400 * s)).isEqualTo("2w");
    assertThat(SessionList.age(NOW, NOW - 120 * 86_400 * s)).isEqualTo("4mo");
    assertThat(SessionList.age(NOW, NOW - 800 * 86_400 * s)).isEqualTo("2y");
  }
}
