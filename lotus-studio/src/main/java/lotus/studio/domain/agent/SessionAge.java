package lotus.studio.domain.agent;

import java.util.List;

/**
 * How long ago a session was written, as the Agent view's sidebar says it beside the session's
 * title (ADR 0114). Pure functions.
 *
 * <p>Laws ({@code SessionAgeLawsTest}): never longer than five characters below a hundred years; an
 * older time never reads as a smaller unit, nor, in the same unit, as a smaller number; the number
 * is at least 1 and below the next unit's length in this one; a time after now is "now"; an unknown
 * time says nothing.
 */
public final class SessionAge {

  private SessionAge() {}

  /** The units of {@link #of}, smallest first. */
  public static final List<String> UNITS = List.of("min", "h", "d", "w", "mo", "y");

  /** The length of each of {@link #UNITS}, in seconds. */
  private static final long[] SECONDS = {
    60, 3_600, 86_400, 7 * 86_400L, 30 * 86_400L, 365 * 86_400L
  };

  /**
   * How long before {@code now} {@code then} was (both in milliseconds since 1970): "now" under a
   * minute (and for a time after {@code now}), else a whole number and the largest of {@link
   * #UNITS} it reaches: "1min", "3h", "2d", "5w", "4mo", "2y"; {@code ""} when either time is
   * unknown ({@code <= 0}).
   */
  public static String of(long now, long then) {
    if (now <= 0 || then <= 0) {
      return "";
    }
    long seconds = (now - then) / 1000;
    if (seconds < SECONDS[0]) {
      return "now";
    }
    int unit = 0;
    while (unit + 1 < SECONDS.length && seconds >= SECONDS[unit + 1]) {
      unit++;
    }
    return seconds / SECONDS[unit] + UNITS.get(unit);
  }
}
