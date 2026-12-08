package lotus.pad.agent;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.RateLimits;

/**
 * What the composer says the session's account has used and the session has cost: each usage
 * window's share, as the backend reported it ({@link RateLimits}), and the dollars the session
 * spent ({@code Session.Usage#spent}). Nothing is worked out that a backend did not say. Pure.
 *
 * <p>Laws ({@code SpendingLawsTest}): the line names every window once, in the backend's order,
 * then the cost; it is empty exactly when there is neither; the level is the highest any window
 * reached.
 */
public final class Spending {

  /** From this share used a window shows in the warning colour. */
  public static final double WARN = 0.8;

  /** From this share used a window shows in the destructive colour. */
  public static final double FULL = 0.95;

  private static final DateTimeFormatter DAY =
      DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH);

  private Spending() {}

  /** How close to a limit the account is: under {@link #WARN}, at it, or at {@link #FULL}. */
  public enum Level {
    NORMAL,
    WARNING,
    CRITICAL
  }

  /**
   * The composer's line: {@code 5h 58% left · Week 64% left · $148.73}; empty when nothing was
   * reported.
   */
  public static String line(RateLimits limits, double spent) {
    var parts = new ArrayList<String>();
    for (var w : limits.windows()) {
      parts.add(
          (w.label().isEmpty() ? w.key() : w.label()) + " " + percent(1 - w.used()) + " left");
    }
    if (spent > 0) {
      parts.add(money(spent));
    }
    return String.join("  ·  ", parts);
  }

  /** The highest level any window of {@code limits} reached. */
  public static Level level(RateLimits limits) {
    double most = limits.windows().stream().mapToDouble(RateLimits.Window::used).max().orElse(0);
    return most >= FULL ? Level.CRITICAL : most >= WARN ? Level.WARNING : Level.NORMAL;
  }

  /**
   * {@code 0.42} as {@code 42%}, never rounded up to 100% before it is all used, nor down to 0%
   * once any is.
   */
  public static String percent(double used) {
    long n = Math.round(used * 100);
    if (n >= 100 && used < 1) {
      n = 99;
    } else if (n == 0 && used > 0) {
      n = 1;
    }
    return n + "%";
  }

  /**
   * Dollars as a person reads them: {@code $148.73}, {@code $1,234.50}, {@code <$0.01} for less
   * than a cent.
   */
  public static String money(double dollars) {
    if (dollars > 0 && dollars < 0.005) {
      return "<$0.01";
    }
    return String.format(Locale.ENGLISH, "$%,.2f", dollars);
  }

  /**
   * When window {@code w} starts again, in {@code zone}: {@code Tue 14:30}; empty when the backend
   * did not say.
   */
  public static Optional<String> resets(RateLimits.Window w, ZoneId zone) {
    return w.resetsAt() == 0
        ? Optional.empty()
        : Optional.of(DAY.format(Instant.ofEpochSecond(w.resetsAt()).atZone(zone)));
  }
}
